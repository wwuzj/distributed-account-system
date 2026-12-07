package com.bank.transaction;

import com.bank.transaction.rule.FrequencyCounter;
import com.bank.transaction.rule.InMemoryFrequencyCounter;
import com.bank.transaction.rule.RuleConfig;
import com.bank.transaction.rule.RuleEngine;
import com.bank.transaction.rule.RiskRuleResult;
import com.bank.common.dto.TransferRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RuleEngineTest {

    private RuleEngine ruleEngine;
    private FrequencyCounter frequencyCounter;

    @BeforeEach
    void setUp() {
        RuleConfig config = new RuleConfig();
        config.setHighAmountThreshold(5000);
        config.setHighFreqWindowMinutes(60);
        config.setHighFreqMaxCount(10);
        config.setBlacklistAccounts(List.of("BLACKLIST_001", "BLACKLIST_002"));
        // T25: RuleEngine 高频统计抽为 FrequencyCounter，测试用内存实现（无 Redis 依赖）
        frequencyCounter = new InMemoryFrequencyCounter(60);
        ruleEngine = new RuleEngine(config, frequencyCounter);
    }

    @Test
    void shouldHitHighAmountFlag() {
        TransferRequest req = buildRequest("A", "B", new BigDecimal("5001"));

        RiskRuleResult result = ruleEngine.evaluate(req);

        assertTrue(result.hasFlag("HIGH_AMOUNT"));
        assertFalse(result.hasFlag("BLACKLIST"));
    }

    @Test
    void shouldNotHitHighAmountForBoundary() {
        TransferRequest req = buildRequest("A", "B", new BigDecimal("5000"));

        RiskRuleResult result = ruleEngine.evaluate(req);

        assertFalse(result.hasFlag("HIGH_AMOUNT"));
    }

    @Test
    void shouldHitBlacklistFlagWhenFromInBlacklist() {
        TransferRequest req = buildRequest("BLACKLIST_001", "B", new BigDecimal("100"));

        RiskRuleResult result = ruleEngine.evaluate(req);

        assertTrue(result.hasFlag("BLACKLIST"));
    }

    @Test
    void shouldHitBlacklistFlagWhenToInBlacklist() {
        TransferRequest req = buildRequest("A", "BLACKLIST_002", new BigDecimal("100"));

        RiskRuleResult result = ruleEngine.evaluate(req);

        assertTrue(result.hasFlag("BLACKLIST"));
    }

    @Test
    void shouldHitHighFreqFlagAfterMaxCount() {
        LocalDateTime baseTime = LocalDateTime.of(2026, 6, 21, 10, 0);
        // 触发 10 笔已被记录的历史交易
        for (int i = 0; i < 10; i++) {
            ruleEngine.evaluate(buildRequest("A", "B", new BigDecimal("10")), baseTime.plusMinutes(i));
        }

        RiskRuleResult result = ruleEngine.evaluate(
                buildRequest("A", "B", new BigDecimal("10")),
                baseTime.plusMinutes(11)
        );

        assertTrue(result.hasFlag("HIGH_FREQ"));
    }

    @Test
    void shouldNotHitHighFreqWhenWindowExpired() {
        LocalDateTime baseTime = LocalDateTime.of(2026, 6, 21, 10, 0);
        for (int i = 0; i < 10; i++) {
            ruleEngine.evaluate(buildRequest("A", "B", new BigDecimal("10")), baseTime.plusMinutes(i));
        }

        // 121 分钟后再发起，已经超过 60 分钟窗口
        RiskRuleResult result = ruleEngine.evaluate(
                buildRequest("A", "B", new BigDecimal("10")),
                baseTime.plusMinutes(121)
        );

        assertFalse(result.hasFlag("HIGH_FREQ"));
    }

    @Test
    void shouldHitMultipleFlags() {
        LocalDateTime baseTime = LocalDateTime.of(2026, 6, 21, 10, 0);
        for (int i = 0; i < 10; i++) {
            ruleEngine.evaluate(buildRequest("BLACKLIST_001", "B", new BigDecimal("10")), baseTime.plusMinutes(i));
        }

        RiskRuleResult result = ruleEngine.evaluate(
                buildRequest("BLACKLIST_001", "B", new BigDecimal("9999")),
                baseTime.plusMinutes(11)
        );

        assertTrue(result.hasFlag("HIGH_AMOUNT"));
        assertTrue(result.hasFlag("BLACKLIST"));
        assertTrue(result.hasFlag("HIGH_FREQ"));
    }

    @Test
    void shouldCalculateRiskScoreCorrectly() {
        assertEquals(0, ruleEngine.calculateRiskScore(null));
        assertEquals(0, ruleEngine.calculateRiskScore(List.of()));
        assertEquals(60, ruleEngine.calculateRiskScore(List.of("BLACKLIST")));
        assertEquals(25, ruleEngine.calculateRiskScore(List.of("HIGH_AMOUNT")));
        assertEquals(20, ruleEngine.calculateRiskScore(List.of("HIGH_FREQ")));
        assertEquals(100, ruleEngine.calculateRiskScore(List.of("BLACKLIST", "HIGH_AMOUNT", "HIGH_FREQ")));
    }

    private TransferRequest buildRequest(String from, String to, BigDecimal amount) {
        TransferRequest req = new TransferRequest();
        req.setFromAccountNo(from);
        req.setToAccountNo(to);
        req.setAmount(amount);
        return req;
    }
}
