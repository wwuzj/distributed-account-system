package com.bank.transaction;

import com.bank.common.dto.RiskAssessResponse;
import com.bank.common.dto.TryResult;
import com.bank.transaction.client.AccountClient;
import com.bank.transaction.client.RiskClient;
import com.bank.transaction.dto.TransferCommand;
import com.bank.transaction.rule.RuleEngine;
import com.bank.transaction.rule.RiskRuleResult;
import com.bank.transaction.entity.Transaction;
import com.bank.transaction.entity.TransactionLog;
import com.bank.transaction.mapper.TransactionLogMapper;
import com.bank.transaction.mapper.TransactionMapper;
import com.bank.transaction.service.impl.TransactionServiceImpl;
import com.bank.common.utils.SnowflakeIdGenerator;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * executeTcc 单测（T18 状态机改造后重写）。
 * 状态推进全部改为条件 UPDATE 抢占（transactionMapper.update），不再走 updateById；
 * 测试通过 mock update 返回 1（抢占成功），以 Redis 终态写入 + 账户侧副作用（confirm/cancel/流水）
 * 作为断言锚点。
 * 中风险路径在 MQ send 抛异常时降级为同步调用 riskClient.assess()，单测借此验证各终态推进。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TccTransactionServiceTest {

    @Mock
    private AccountClient accountClient;

    @Mock
    private RiskClient riskClient;

    @Mock
    private RuleEngine ruleEngine;

    @Mock
    private TransactionMapper transactionMapper;

    @Mock
    private TransactionLogMapper txLogMapper;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private RocketMQTemplate rocketMQTemplate;

    @Mock
    private SnowflakeIdGenerator snowflake;

    private TransactionServiceImpl transactionService;

    /** 记录写入 Redis 的状态序列（终态/中间态推进轨迹） */
    private final List<String> redisStatuses = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // 纯 Mockito 环境无 MyBatis-Plus 启动流程，手动初始化实体的 Lambda 缓存
        // （条件 UPDATE 的 LambdaUpdateWrapper.eq/set 需要该缓存解析列名）
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Transaction.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        // T18: 条件 UPDATE 抢占全部成功
        when(transactionMapper.update(isNull(), any())).thenReturn(1);
        // MQ send 在测试环境不可用，触发降级同步调用 riskClient（保留同步路径作为降级和测试用途）
        doThrow(new RuntimeException("MQ not available in test")).when(rocketMQTemplate)
                .send(anyString(), any());
        doAnswer(invocation -> {
            redisStatuses.add(invocation.getArgument(1));
            return null;
        }).when(valueOperations).set(anyString(), anyString(), any(Duration.class));
        transactionService = new TransactionServiceImpl(
                accountClient, riskClient, ruleEngine,
                transactionMapper, txLogMapper, redisTemplate,
                snowflake, rocketMQTemplate, new SimpleMeterRegistry());
    }

    @Test
    void executeTccShouldTryConfirmAndWriteTransactionLogs() {
        when(accountClient.tryFreeze(eq("A"), anyString(), eq(new BigDecimal("30.00")), eq("DEBIT")))
                .thenReturn(TryResult.success());
        when(accountClient.tryFreeze(eq("B"), anyString(), eq(new BigDecimal("30.00")), eq("CREDIT")))
                .thenReturn(TryResult.success());
        when(transactionMapper.selectOne(any())).thenReturn(buildTx("TX_TEST_001", "PROCESSING"));
        mockRuleEngineMediumRisk();
        mockRiskPass();

        transactionService.executeTcc(new TransferCommand("TX_TEST_001", "A", "B", new BigDecimal("30.00")));

        verify(accountClient).tryFreeze("A", "TX_TEST_001", new BigDecimal("30.00"), "DEBIT");
        verify(accountClient).tryFreeze("B", "TX_TEST_001", new BigDecimal("30.00"), "CREDIT");
        verify(accountClient).confirm("A", "TX_TEST_001");
        verify(accountClient).confirm("B", "TX_TEST_001");

        ArgumentCaptor<TransactionLog> logCaptor = ArgumentCaptor.forClass(TransactionLog.class);
        verify(txLogMapper, times(2)).insert(logCaptor.capture());
        List<TransactionLog> logs = logCaptor.getAllValues();
        assertEquals("DEBIT", logs.get(0).getType());
        assertEquals(0, new BigDecimal("-30.00").compareTo(logs.get(0).getAmount()));
        assertEquals("CREDIT", logs.get(1).getType());
        assertEquals(0, new BigDecimal("30.00").compareTo(logs.get(1).getAmount()));

        // 状态轨迹：转异步风控(PENDING_REVIEW) → 同步降级 PASS → 确认(CONFIRMED)
        assertEquals(List.of("PENDING_REVIEW", "CONFIRMED"), redisStatuses);
    }

    @Test
    void executeTccShouldSkipWhenNotProcessing() {
        // T18 状态守卫：终态/中间态交易重复投递直接跳过，不产生任何副作用
        when(transactionMapper.selectOne(any())).thenReturn(buildTx("TX_TEST_005", "CONFIRMED"));

        transactionService.executeTcc(new TransferCommand("TX_TEST_005", "A", "B", new BigDecimal("30.00")));

        verify(accountClient, never()).tryFreeze(anyString(), anyString(), any(), anyString());
        verify(accountClient, never()).confirm(anyString(), anyString());
        verify(accountClient, never()).cancel(anyString(), anyString());
        assertTrue(redisStatuses.isEmpty());
    }

    @Test
    void executeTccShouldCancelDebitWhenCreditTryFails() {
        when(accountClient.tryFreeze(eq("A"), anyString(), eq(new BigDecimal("30.00")), eq("DEBIT")))
                .thenReturn(TryResult.success());
        when(accountClient.tryFreeze(eq("B"), anyString(), eq(new BigDecimal("30.00")), eq("CREDIT")))
                .thenReturn(TryResult.fail("入金账户Try失败"));
        when(transactionMapper.selectOne(any())).thenReturn(buildTx("TX_TEST_002", "PROCESSING"));
        mockRuleEngineMediumRisk();

        // T19: Try 阶段失败不再上抛（落入中间态由补偿兜底），交易被无条件 cancel 回滚
        assertDoesNotThrow(() -> transactionService.executeTcc(
                new TransferCommand("TX_TEST_002", "A", "B", new BigDecimal("30.00"))));

        verify(accountClient).cancel("A", "TX_TEST_002");
        verify(accountClient).cancel("B", "TX_TEST_002");  // 无条件 cancel 双账户
        verify(accountClient, never()).confirm(anyString(), anyString());
        verify(txLogMapper, never()).insert(any());
        assertEquals(List.of("CANCELLED"), redisStatuses);
    }

    @Test
    void executeTccShouldNotCancelWhenConfirmStartedAndConfirmFails() {
        when(accountClient.tryFreeze(eq("A"), anyString(), eq(new BigDecimal("30.00")), eq("DEBIT")))
                .thenReturn(TryResult.success());
        when(accountClient.tryFreeze(eq("B"), anyString(), eq(new BigDecimal("30.00")), eq("CREDIT")))
                .thenReturn(TryResult.success());
        doThrow(new RuntimeException("Confirm B失败")).when(accountClient).confirm(eq("B"), anyString());
        when(transactionMapper.selectOne(any())).thenReturn(buildTx("TX_TEST_003", "PROCESSING"));
        mockRuleEngineMediumRisk();
        mockRiskPass();

        // T18: Confirm 失败由 confirmAndFinish 内部处理（停留 CONFIRM_FAILED 等补偿幂等重试），不上抛
        assertDoesNotThrow(() -> transactionService.executeTcc(
                new TransferCommand("TX_TEST_003", "A", "B", new BigDecimal("30.00"))));

        verify(accountClient, never()).cancel(anyString(), anyString());
        verify(txLogMapper, never()).insert(any());
        assertEquals(List.of("PENDING_REVIEW", "CONFIRM_FAILED"), redisStatuses);
    }

    @Test
    void executeTccShouldBlockAndCancelWhenRiskSaysBlock() {
        when(accountClient.tryFreeze(eq("A"), anyString(), eq(new BigDecimal("30.00")), eq("DEBIT")))
                .thenReturn(TryResult.success());
        when(accountClient.tryFreeze(eq("B"), anyString(), eq(new BigDecimal("30.00")), eq("CREDIT")))
                .thenReturn(TryResult.success());
        when(transactionMapper.selectOne(any())).thenReturn(buildTx("TX_TEST_004", "PROCESSING"));
        mockRuleEngineMediumRisk();
        mockRiskBlock();

        transactionService.executeTcc(new TransferCommand("TX_TEST_004", "A", "B", new BigDecimal("30.00")));

        verify(accountClient).cancel("A", "TX_TEST_004");
        verify(accountClient).cancel("B", "TX_TEST_004");
        verify(accountClient, never()).confirm(anyString(), anyString());
        verify(txLogMapper, never()).insert(any());
        // T18: BLOCK 终态统一为 BLOCKED（原异步路径为 CANCELLED）
        assertEquals(List.of("PENDING_REVIEW", "BLOCKED"), redisStatuses);
    }

    @Test
    void transferShouldRejectDuplicateTxNoByRedis() {
        when(valueOperations.setIfAbsent(eq("tx:TX_DUPLICATE_001"), eq("PROCESSING"), eq(Duration.ofHours(24))))
                .thenReturn(false);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> transactionService.transfer("TX_DUPLICATE_001", "A", "B", new BigDecimal("30.00")));

        assertEquals("重复交易请求", ex.getMessage());
        verify(transactionMapper, never()).insert(any());
        verify(accountClient, never()).tryFreeze(anyString(), anyString(), any(), anyString());
    }

    private Transaction buildTx(String txNo, String status) {
        Transaction tx = new Transaction();
        tx.setTxNo(txNo);
        tx.setFromAccountNo("A");
        tx.setToAccountNo("B");
        tx.setAmount(new BigDecimal("30.00"));
        tx.setStatus(status);
        tx.setVersion(1);
        return tx;
    }

    private void mockRuleEngineMediumRisk() {
        RiskRuleResult result = new RiskRuleResult();
        result.addFlag("HIGH_AMOUNT");
        when(ruleEngine.evaluate(any())).thenReturn(result);
        when(ruleEngine.calculateRiskScore(anyList())).thenReturn(25);
    }

    private void mockRiskPass() {
        RiskAssessResponse pass = new RiskAssessResponse();
        pass.setDecision("PASS");
        pass.setReason("测试-通过");
        when(riskClient.assess(anyString(), anyString(), anyString(), any(), anyList())).thenReturn(pass);
    }

    private void mockRiskBlock() {
        RiskAssessResponse block = new RiskAssessResponse();
        block.setDecision("BLOCK");
        block.setReason("黑名单拦截-测试");
        when(riskClient.assess(anyString(), anyString(), anyString(), any(), anyList())).thenReturn(block);
    }
}
