package com.bank.ai;

import com.bank.ai.agent.RiskAgent;
import com.bank.ai.agent.model.RiskDecision;
import com.bank.ai.agent.model.TransactionInfo;
import com.bank.ai.config.AiFailoverConfig;
import com.bank.ai.llm.LlmClient;
import com.bank.ai.tool.RiskTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RiskAgentTest {

    private LlmClient llmClient;
    private RiskTools riskTools;
    private StringRedisTemplate stringRedisTemplate;
    private RiskAgent riskAgent;

    @BeforeEach
    void setUp() {
        llmClient = mock(LlmClient.class);
        riskTools = mock(RiskTools.class);
        stringRedisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(riskTools.queryAccountAge(anyString())).thenReturn(100L);
        when(riskTools.queryTransactionHistory(anyString(), anyInt())).thenReturn(Collections.emptyList());
        riskAgent = new RiskAgent(llmClient, riskTools, new AiFailoverConfig(), stringRedisTemplate, 300);
    }

    @Test
    void shouldBackstopToBlockWhenLlmUnavailableAndBlacklist() {
        // LLM 不可用走超时降级（默认 PASS），但黑名单触发安全兜底强制 BLOCK
        when(llmClient.isAvailable()).thenReturn(false);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(60);

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("BLACKLIST"));

        assertEquals("BLOCK", decision.getDecision());
        assertEquals(60, decision.getRiskScore());
        verify(llmClient, never()).chat(anyString(), anyString());
    }

    @Test
    void shouldBackstopToBlockWhenLlmUnavailableAndHighScore() {
        // 风险分 >= 80 触发安全兜底，即使默认超时降级是 PASS
        when(llmClient.isAvailable()).thenReturn(false);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(85);

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT", "HIGH_FREQ"));

        assertEquals("BLOCK", decision.getDecision());
    }

    @Test
    void shouldTimeoutFallbackToPassForMediumScore() {
        // 超时降级默认 PASS：中等分但未触发兜底 -> PASS
        when(llmClient.isAvailable()).thenReturn(false);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(45);

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT", "HIGH_FREQ"));

        assertEquals("PASS", decision.getDecision());
    }

    @Test
    void shouldTimeoutFallbackToPassWhenLlmThrowsResourceAccess() {
        // 模拟读超时（RestTemplate 抛 ResourceAccessException）-> 超时降级 PASS
        when(llmClient.isAvailable()).thenReturn(true);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(30);
        when(llmClient.chat(anyString(), anyString()))
                .thenThrow(new ResourceAccessException("Read timed out"));

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT"));

        assertEquals("PASS", decision.getDecision());
    }

    @Test
    void shouldParseLlmJsonResponse() {
        when(llmClient.isAvailable()).thenReturn(true);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(85);
        when(llmClient.chat(anyString(), anyString())).thenReturn(
                "分析结果如下：```json\n{\"decision\":\"BLOCK\",\"reason\":\"高额且账龄短\",\"confidence\":0.92,\"riskScore\":85}\n```");

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT"));

        assertEquals("BLOCK", decision.getDecision());
        assertEquals(0.92, decision.getConfidence(), 0.0001);
        assertEquals(85, decision.getRiskScore());
    }

    @Test
    void shouldParseFailureFallbackToManualReviewWhenInvalidJson() {
        // LLM 给了内容但不含 JSON -> 解析失败 -> 转人工
        when(llmClient.isAvailable()).thenReturn(true);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(30);
        when(llmClient.chat(anyString(), anyString())).thenReturn("我无法判断");

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT"));

        assertEquals("MANUAL_REVIEW", decision.getDecision());
    }

    @Test
    void shouldParseFailureFallbackWhenDecisionEnumInvalid() {
        // JSON 合法但 decision 非法枚举 -> 格式校验失败 -> 转人工
        when(llmClient.isAvailable()).thenReturn(true);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(30);
        when(llmClient.chat(anyString(), anyString())).thenReturn(
                "{\"decision\":\"UNKNOWN\",\"reason\":\"x\",\"confidence\":0.5,\"riskScore\":30}");

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT"));

        assertEquals("MANUAL_REVIEW", decision.getDecision());
    }

    @Test
    void shouldParseFailureFallbackWhenRiskScoreOutOfRange() {
        // riskScore 越界 -> 格式校验失败 -> 转人工
        when(llmClient.isAvailable()).thenReturn(true);
        when(riskTools.calculateRiskScore(anyList())).thenReturn(30);
        when(llmClient.chat(anyString(), anyString())).thenReturn(
                "{\"decision\":\"PASS\",\"reason\":\"x\",\"confidence\":0.5,\"riskScore\":150}");

        RiskDecision decision = riskAgent.assess(buildTx(), List.of("HIGH_AMOUNT"));

        assertEquals("MANUAL_REVIEW", decision.getDecision());
    }

    private TransactionInfo buildTx() {
        TransactionInfo tx = new TransactionInfo();
        tx.setTxNo("TX_RISK_001");
        tx.setFromAccountNo("A");
        tx.setToAccountNo("B");
        tx.setAmount(new BigDecimal("8000"));
        return tx;
    }
}
