package com.bank.transaction.service.impl;

import com.bank.common.dto.RiskAssessCommand;
import com.bank.common.dto.RiskAssessResponse;
import com.bank.common.dto.RiskResultCommand;
import com.bank.common.dto.TransferRequest;
import com.bank.common.dto.TryResult;
import com.bank.common.enums.TransactionStatus;
import com.bank.common.utils.SnowflakeIdGenerator;
import com.bank.transaction.client.AccountClient;
import com.bank.transaction.client.RiskClient;
import com.bank.transaction.dto.TransactionStatusResponse;
import com.bank.transaction.dto.TransferCommand;
import com.bank.transaction.rule.RuleEngine;
import com.bank.transaction.rule.RiskRuleResult;
import com.bank.transaction.entity.Transaction;
import com.bank.transaction.entity.TransactionLog;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.bank.transaction.mapper.TransactionLogMapper;
import com.bank.transaction.mapper.TransactionMapper;
import com.bank.transaction.service.TransactionService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.math.BigDecimal;
import java.time.Duration;

import static com.bank.common.enums.TransactionStatus.BLOCKED;
import static com.bank.common.enums.TransactionStatus.CANCELLED;
import static com.bank.common.enums.TransactionStatus.CONFIRMED;
import static com.bank.common.enums.TransactionStatus.CONFIRM_FAILED;
import static com.bank.common.enums.TransactionStatus.PENDING_REVIEW;
import static com.bank.common.enums.TransactionStatus.PROCESSING;
import static com.bank.common.enums.TransactionStatus.TRYING;

/**
 * 转账服务（T7 异步解耦；T17/T18/T20/T21 状态机加固）。
 *
 * 核心原则（T18）：一切状态推进都是"先条件 UPDATE 抢状态（数据库原子 CAS），
 * 抢到后再做远程资金动作，抢不到直接退出"。消费者 / 人工审核 / 风控回写 / 补偿任务
 * 四类并发推进方在同一笔交易上因此天然互斥，且失败时状态停留在补偿任务可恢复的中间态：
 * - TRYING        = Try 已开始（补偿：无条件 cancel）
 * - CONFIRM_FAILED = Confirm 已开始（补偿：幂等重试 confirm + 补写流水）
 * - PENDING_REVIEW = 等待风控结果或人工审核
 *
 * transfer()：仅校验 + Redis 幂等 + 发 RocketMQ 事务消息，立即返回受理 txNo。
 * executeTcc()：由消费者异步调用；入口抢占 PROCESSING→TRYING，重复投递直接跳过。
 */
@Service
public class TransactionServiceImpl implements TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionServiceImpl.class);
    private static final String TRANSFER_TOPIC = "transfer-commands";
    private static final String RISK_ASSESS_TOPIC = "risk-assess-commands";

    private final AccountClient accountClient;
    private final RiskClient riskClient;
    private final RuleEngine ruleEngine;
    private final TransactionMapper transactionMapper;
    private final TransactionLogMapper txLogMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SnowflakeIdGenerator snowflake;       // T14
    private final RocketMQTemplate rocketMQTemplate;    // T7

    // T9: 可观测性指标（埋点在 executeTcc 的 TCC 全流程上）
    private final MeterRegistry meterRegistry;      // Micrometer 指标注册中心，负责将下列指标暴露给 Prometheus 采集
    private final Timer transferTimer;              // 转账TCC全流程耗时(ms): transaction.transfer.duration，评估转账时延/性能
    private final Counter riskPassCounter;          // 风控放行次数: transaction.risk.decision{decision=PASS}，低风险直接 Confirm + LLM 回写 PASS
    private final Counter riskBlockCounter;         // 风控拦截次数: transaction.risk.decision{decision=BLOCK}，规则引擎高风险拒绝 + LLM 回写 BLOCK
    private final Counter riskReviewCounter;        // 转人工审核次数: transaction.risk.decision{decision=MANUAL_REVIEW}，中风险送 LLM / LLM 建议人工
    private final Counter transferFailCounter;      // 转账失败次数(已回滚): transaction.transfer.failure，TCC 执行失败回滚 + Confirm 阶段失败

    public TransactionServiceImpl(AccountClient accountClient,
                                  RiskClient riskClient,
                                  RuleEngine ruleEngine,
                                  TransactionMapper transactionMapper,
                                  TransactionLogMapper txLogMapper,
                                  StringRedisTemplate redisTemplate,
                                  SnowflakeIdGenerator snowflake,
                                  RocketMQTemplate rocketMQTemplate,
                                  MeterRegistry meterRegistry) {
        this.accountClient = accountClient;
        this.riskClient = riskClient;
        this.ruleEngine = ruleEngine;
        this.transactionMapper = transactionMapper;
        this.txLogMapper = txLogMapper;
        this.redisTemplate = redisTemplate;
        this.snowflake = snowflake;
        this.rocketMQTemplate = rocketMQTemplate;
        this.meterRegistry = meterRegistry;
        this.transferTimer = Timer.builder("transaction.transfer.duration")
                .description("转账TCC全流程耗时(毫秒)").register(meterRegistry);
        this.riskPassCounter = Counter.builder("transaction.risk.decision")
                .tag("decision", "PASS").register(meterRegistry);
        this.riskBlockCounter = Counter.builder("transaction.risk.decision")
                .tag("decision", "BLOCK").register(meterRegistry);
        this.riskReviewCounter = Counter.builder("transaction.risk.decision")
                .tag("decision", "MANUAL_REVIEW").register(meterRegistry);
        this.transferFailCounter = Counter.builder("transaction.transfer.failure")
                .register(meterRegistry);
    }

    /**
     * T7: 异步受理转账。仅校验 + 幂等 + 发事务消息，立即返回 txNo。
     * T20: 检查事务消息 SendResult 的本地事务状态——半消息发送成功但本地事务 ROLLBACK 时
     * sendMessageInTransaction 不抛异常，必须显式检查，否则交易"凭空消失"且幂等键残留 24h 阻止重试。
     */
    @Override
    public String transfer(String txNo, String fromAccountNo, String toAccountNo, BigDecimal amount) {
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("转账金额必须大于 0");
        }
        if (fromAccountNo.equals(toAccountNo)) {
            throw new IllegalArgumentException("不能向同一账户转账");
        }

        String finalTxNo = txNo == null || txNo.isBlank() ? snowflake.generateIdStr() : txNo;
        String redisKey = "tx:" + finalTxNo;
        Boolean firstRequest = redisTemplate.opsForValue()
                .setIfAbsent(redisKey, "PROCESSING", Duration.ofHours(24));
        if (!Boolean.TRUE.equals(firstRequest)) {
            throw new IllegalStateException("重复交易请求");
        }

        // DB 兜底幂等（T17 配合 uk_tx_no 唯一索引彻底闭合）：Redis 键过期后同 txNo 重复提交，
        // 此处快速失败；即使并发穿透，落库处唯一约束也会兜底（监听器捕获冲突视为幂等命中 COMMIT）。
        Transaction existing = transactionMapper.selectOne(
                new LambdaQueryWrapper<Transaction>().eq(Transaction::getTxNo, finalTxNo));
        if (existing != null) {
            redisTemplate.delete(redisKey);
            throw new IllegalStateException("交易已存在，当前状态: " + existing.getStatus());
        }

        TransferCommand cmd = new TransferCommand(finalTxNo, fromAccountNo, toAccountNo, amount);
        String payload;
        try {
            payload = objectMapper.writeValueAsString(cmd);
        } catch (JsonProcessingException e) {
            redisTemplate.delete(redisKey);
            throw new RuntimeException("转账命令序列化失败", e);
        }
        try {
            TransactionSendResult sendResult = rocketMQTemplate.sendMessageInTransaction(
                    TRANSFER_TOPIC,
                    MessageBuilder.withPayload(payload)
                            .setHeader(RocketMQHeaders.KEYS, finalTxNo)   // T19: txNo 作消息 key，同笔交易路由到同队列
                            .build(),
                    null);
            if (sendResult == null
                    || sendResult.getLocalTransactionState() == LocalTransactionState.ROLLBACK_MESSAGE) {
                redisTemplate.delete(redisKey);
                throw new IllegalStateException("转账受理失败(本地事务回滚,交易未落库)");
            }
        } catch (RuntimeException e) {
            redisTemplate.delete(redisKey);
            if (e instanceof IllegalStateException) {
                throw e;
            }
            throw new RuntimeException("转账受理失败(消息发送异常): " + e.getMessage(), e);
        }
        log.info("转账已受理(异步), txNo={}", finalTxNo);
        return finalTxNo;
    }

    /**
     * T7: 由消费者调用，执行 TCC 全流程（Try -> 风控 -> Confirm/Cancel）。
     * T18: 入口先做状态守卫 + 原子抢占 PROCESSING→TRYING——重复投递/并发消费直接跳过；
     * 各推进点均"先抢状态再做资金动作"，失败落入补偿可恢复的中间态。
     * T19: TCC 阶段失败不再上抛（重放由状态守卫幂等跳过、恢复由补偿任务负责），仅抢占前异常上抛走 MQ 重试。
     */
    @Override
    public void executeTcc(TransferCommand cmd) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String txNo = cmd.getTxNo();
        String fromAccountNo = cmd.getFromAccountNo();
        String toAccountNo = cmd.getToAccountNo();
        BigDecimal amount = cmd.getAmount();
        String redisKey = "tx:" + txNo;

        Transaction tx = transactionMapper.selectOne(
                new LambdaQueryWrapper<Transaction>().eq(Transaction::getTxNo, txNo));
        if (tx == null) {
            log.error("executeTcc: 交易不存在, txNo={}", txNo);
            sample.stop(transferTimer);
            return;
        }

        // T18 状态守卫：仅 PROCESSING 可执行（终态/中间态一律跳过，覆盖重复投递与重放）
        if (!PROCESSING.name().equals(tx.getStatus())) {
            log.info("executeTcc: 交易状态非 PROCESSING({}), 跳过重复消息, txNo={}", tx.getStatus(), txNo);
            sample.stop(transferTimer);
            return;
        }

        // 任务1：规则引擎前置（本地 <10ms），根据风险分层处理
        TransferRequest ruleRequest = new TransferRequest();
        ruleRequest.setTxNo(txNo);
        ruleRequest.setFromAccountNo(fromAccountNo);
        ruleRequest.setToAccountNo(toAccountNo);
        ruleRequest.setAmount(amount);
        RiskRuleResult ruleResult = ruleEngine.evaluate(ruleRequest);
        int riskScore = ruleEngine.calculateRiskScore(ruleResult.getFlags());

        // 高风险（黑名单或 riskScore>=80）：直接拒绝，不 Try、不冻结资金
        if (ruleResult.hasFlag("BLACKLIST") || riskScore >= 80) {
            riskBlockCounter.increment();
            String reason = "规则引擎拦截: flags=" + ruleResult.getFlags() + ", riskScore=" + riskScore;
            if (claim(tx.getId(), PROCESSING, BLOCKED, null, reason)) {
                redisTemplate.opsForValue().set(redisKey, BLOCKED.name(), Duration.ofHours(24));
                log.warn("交易被规则引擎拦截(高风险), txNo={}, flags={}, riskScore={}", txNo, ruleResult.getFlags(), riskScore);
            }
            sample.stop(transferTimer);
            return;
        }

        // T18: 原子抢占 PROCESSING→TRYING（Try 已开始的语义）。抢不到 = 其他消费者/补偿已推进，直接返回。
        if (!claim(tx.getId(), PROCESSING, TRYING, null, null)) {
            log.info("executeTcc: PROCESSING→TRYING 抢占失败(已被并发推进), txNo={}", txNo);
            sample.stop(transferTimer);
            return;
        }

        try {
            TryResult fromTry = accountClient.tryFreeze(fromAccountNo, txNo, amount, "DEBIT");
            if (fromTry == null || !fromTry.isSuccess()) {
                throw new RuntimeException(fromTry == null ? "出金账户Try失败" : fromTry.getMessage());
            }

            TryResult toTry = accountClient.tryFreeze(toAccountNo, txNo, amount, "CREDIT");
            if (toTry == null || !toTry.isSuccess()) {
                throw new RuntimeException(toTry == null ? "入金账户Try失败" : toTry.getMessage());
            }

            // 低风险（规则无命中）：跳过 LLM，直接 Confirm
            if (ruleResult.isEmpty()) {
                riskPassCounter.increment();
                confirmAndFinish(tx.getId(), txNo, fromAccountNo, toAccountNo, amount, TRYING);
                sample.stop(transferTimer);
                return;
            }

            // 中风险：推进 PENDING_REVIEW 后发 MQ 给 ai-service 做 LLM 评估。
            // 抢占失败仅可能与补偿任务竞态（TRYING 停留超时被取消）→ 回滚已成功的 Try。
            riskReviewCounter.increment();
            if (!claim(tx.getId(), TRYING, PENDING_REVIEW, null, null)) {
                log.warn("TRYING→PENDING_REVIEW 抢占失败, 回滚已冻结资金, txNo={}", txNo);
                cancelTriedAccounts(fromAccountNo, toAccountNo, txNo);
                sample.stop(transferTimer);
                return;
            }
            // T27: 记录风控命令发送时间（超时判定锚点，不再被无关更新重置）与原始 flags（超时重发还原用）
            transactionMapper.update(null, new LambdaUpdateWrapper<Transaction>()
                    .eq(Transaction::getId, tx.getId())
                    .eq(Transaction::getStatus, PENDING_REVIEW.name())
                    .set(Transaction::getRiskSentTime, java.time.LocalDateTime.now())
                    .set(Transaction::getRiskFlags, String.join(",", ruleResult.getFlags())));
            redisTemplate.opsForValue().set(redisKey, PENDING_REVIEW.name(), Duration.ofHours(24));
            log.info("交易转异步风控评估, txNo={}, flags={}", txNo, ruleResult.getFlags());

            try {
                RiskAssessCommand riskCmd = new RiskAssessCommand(
                        txNo, fromAccountNo, toAccountNo, amount, ruleResult.getFlags());
                rocketMQTemplate.send(RISK_ASSESS_TOPIC,
                        MessageBuilder.withPayload(objectMapper.writeValueAsString(riskCmd))
                                .setHeader(RocketMQHeaders.KEYS, txNo)
                                .build());
            } catch (Exception mqEx) {
                // MQ 发送失败：降级同步调用风控，立即推进终态
                log.warn("MQ 发送失败，降级同步调用风控, txNo={}, err={}", txNo, mqEx.getMessage());
                RiskAssessResponse risk = riskClient.assess(
                        txNo, fromAccountNo, toAccountNo, amount, ruleResult.getFlags());
                applyRiskDecision(tx.getId(), txNo, fromAccountNo, toAccountNo, amount,
                        risk.getDecision(), toJson(risk));
            }

        } catch (Exception e) {
            transferFailCounter.increment();
            // 此处只会捕获"Confirm 开始之前"的失败（Try 失败/风控评估失败），
            // 无条件 cancel 双账户（账户端幂等：有 FROZEN 解冻/无记录插 REDO/已终态 return），
            // 再条件推进 CANCELLED。Confirm 阶段失败由 confirmAndFinish 内部落 CONFIRM_FAILED。
            cancelTriedAccounts(fromAccountNo, toAccountNo, txNo);
            claimFromAny(tx.getId(), "TCC执行失败: " + e.getMessage(), CANCELLED, TRYING, PENDING_REVIEW);
            redisTemplate.opsForValue().set(redisKey, CANCELLED.name(), Duration.ofHours(24));
            log.error("转账TCC执行失败, 已回滚双账户, txNo={}", txNo, e);
        } finally {
            sample.stop(transferTimer);
        }
    }

    /**
     * T18: 确认并收尾（低风险直通、PASS 风控结果、人工审核通过 共用）。
     * 先抢占 expectedStatus→CONFIRM_FAILED（语义：Confirm 已开始，补偿任务会幂等重试 confirm 并补写流水），
     * 再 confirm 双账户 + 写流水，最后推进 CONFIRMED。抢占失败 = 并发方已推进，直接返回。
     * confirm 失败不上抛：状态停留 CONFIRM_FAILED 由补偿任务恢复，重放消息被状态守卫跳过。
     */
    private void confirmAndFinish(Long id, String txNo, String fromAccountNo, String toAccountNo,
                                  BigDecimal amount, TransactionStatus expectedStatus) {
        if (!claim(id, expectedStatus, CONFIRM_FAILED, null, null)) {
            log.warn("{}→CONFIRM_FAILED 抢占失败(已被并发推进), txNo={}", expectedStatus, txNo);
            return;
        }
        try {
            accountClient.confirm(fromAccountNo, txNo);
            accountClient.confirm(toAccountNo, txNo);
            writeTransactionLogs(txNo, fromAccountNo, toAccountNo, amount);
            if (claim(id, CONFIRM_FAILED, CONFIRMED, null, null)) {
                redisTemplate.opsForValue().set("tx:" + txNo, CONFIRMED.name(), Duration.ofHours(24));
                log.info("交易已确认, txNo={}", txNo);
            }
        } catch (Exception e) {
            transferFailCounter.increment();
            transactionMapper.update(null, new LambdaUpdateWrapper<Transaction>()
                    .eq(Transaction::getId, id)
                    .eq(Transaction::getStatus, CONFIRM_FAILED.name())
                    .set(Transaction::getFailReason, "Confirm失败: " + e.getMessage()));
            redisTemplate.opsForValue().set("tx:" + txNo, CONFIRM_FAILED.name(), Duration.ofHours(24));
            log.error("Confirm 失败, 状态停留 CONFIRM_FAILED 等待补偿重试, txNo={}", txNo, e);
        }
    }

    /**
     * T18: 依据风控决策推进 PENDING_REVIEW 交易（先抢状态再做资金动作）：
     * - BLOCK        → 抢 PENDING_REVIEW→TRYING, cancel 双账户, 推进 BLOCKED（T18 统一 BLOCK 终态）
     * - PASS         → confirmAndFinish（PENDING_REVIEW→CONFIRM_FAILED→CONFIRMED）
     * - MANUAL_REVIEW → 仅回写 riskResult（条件更新，仅当仍为 PENDING_REVIEW 时生效；
     *                   riskResult 非空后补偿任务改用 24h 人工审核超时而非 5min 异步超时）
     */
    private void applyRiskDecision(Long id, String txNo, String fromAccountNo, String toAccountNo,
                                   BigDecimal amount, String decision, String riskResultJson) {
        String d = decision == null ? "MANUAL_REVIEW" : decision;
        switch (d) {
            case "BLOCK" -> {
                riskBlockCounter.increment();
                if (!claim(id, PENDING_REVIEW, TRYING, riskResultJson, "风控拦截")) {
                    log.info("风控 BLOCK 结果到达时交易已被推进, 跳过, txNo={}", txNo);
                    return;
                }
                cancelTriedAccounts(fromAccountNo, toAccountNo, txNo);
                claim(id, TRYING, BLOCKED, null, "风控拦截");
                redisTemplate.opsForValue().set("tx:" + txNo, BLOCKED.name(), Duration.ofHours(24));
                log.warn("交易被风控拦截, txNo={}", txNo);
            }
            case "PASS" -> {
                riskPassCounter.increment();
                confirmAndFinish(id, txNo, fromAccountNo, toAccountNo, amount, PENDING_REVIEW);
            }
            default -> {
                riskReviewCounter.increment();
                transactionMapper.update(null, new LambdaUpdateWrapper<Transaction>()
                        .eq(Transaction::getId, id)
                        .eq(Transaction::getStatus, PENDING_REVIEW.name())
                        .set(Transaction::getRiskResult, riskResultJson));
                log.info("交易转人工审核, txNo={}", txNo);
            }
        }
    }

    /**
     * 问题2：无条件对双账户调 cancel。靠 account-service cancel 幂等性兜底
     * （有 FROZEN 解冻/无记录插 REDO/已终态 return），覆盖 Try 成功但响应丢失等悬挂场景。
     */
    private void cancelTriedAccounts(String fromAccountNo, String toAccountNo, String txNo) {
        accountClient.cancel(fromAccountNo, txNo);
        accountClient.cancel(toAccountNo, txNo);
    }

    /**
     * T17: 写一借一贷两条流水；捕获 (tx_no,type) 唯一约束冲突 = 已写过（重放/补偿重试），跳过即可。
     */
    private void writeTransactionLogs(String txNo, String fromAccountNo, String toAccountNo, BigDecimal amount) {
        TransactionLog debitLog = new TransactionLog();
        debitLog.setTxNo(txNo);
        debitLog.setAccountNo(fromAccountNo);
        debitLog.setAmount(amount.negate());
        debitLog.setType("DEBIT");
        debitLog.setCounterpartAccountNo(toAccountNo);
        try {
            txLogMapper.insert(debitLog);
        } catch (DuplicateKeyException e) {
            log.info("DEBIT 流水已存在(幂等跳过), txNo={}", txNo);
        }

        TransactionLog creditLog = new TransactionLog();
        creditLog.setTxNo(txNo);
        creditLog.setAccountNo(toAccountNo);
        creditLog.setAmount(amount);
        creditLog.setType("CREDIT");
        creditLog.setCounterpartAccountNo(fromAccountNo);
        try {
            txLogMapper.insert(creditLog);
        } catch (DuplicateKeyException e) {
            log.info("CREDIT 流水已存在(幂等跳过), txNo={}", txNo);
        }
    }

    private String toJson(RiskAssessResponse risk) {
        try {
            return objectMapper.writeValueAsString(risk);
        } catch (JsonProcessingException e) {
            log.warn("风控结果序列化失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 人工审核 PENDING_REVIEW 交易（T6；T18 改为先抢状态再做资金动作）。
     * 通过：PENDING_REVIEW→CONFIRM_FAILED→Confirm→CONFIRMED（中途失败由补偿重试 Confirm）。
     * 拒绝：PENDING_REVIEW→TRYING→Cancel 双账户→CANCELLED（失败停留 TRYING 由补偿再取消）。
     */
    @Override
    public void reviewTransaction(String txNo, boolean approved, String reviewer) {
        Transaction tx = transactionMapper.selectOne(
                new LambdaQueryWrapper<Transaction>().eq(Transaction::getTxNo, txNo));
        if (tx == null) {
            throw new IllegalArgumentException("交易不存在: " + txNo);
        }
        if (!PENDING_REVIEW.name().equals(tx.getStatus())) {
            log.info("交易 {} 当前状态 {}，非 PENDING_REVIEW，跳过审核（可能已处理）", txNo, tx.getStatus());
            return;
        }
        if (approved) {
            confirmAndFinish(tx.getId(), txNo, tx.getFromAccountNo(), tx.getToAccountNo(),
                    tx.getAmount(), PENDING_REVIEW);
            log.info("交易 {} 审核通过(reviewer={})", txNo, reviewer);
        } else {
            if (!claim(tx.getId(), PENDING_REVIEW, TRYING, null, "人工审核拒绝(reviewer=" + reviewer + ")")) {
                log.info("交易 {} 审核拒绝时状态已被并发推进, 跳过", txNo);
                return;
            }
            cancelTriedAccounts(tx.getFromAccountNo(), tx.getToAccountNo(), txNo);
            claim(tx.getId(), TRYING, CANCELLED, null, null);
            redisTemplate.opsForValue().set("tx:" + txNo, CANCELLED.name(), Duration.ofHours(24));
            log.info("交易 {} 审核拒绝, 已取消(reviewer={})", txNo, reviewer);
        }
    }

    /**
     * 处理异步风控评估结果（任务2；T18 状态机加固）。由 RiskResultConsumer 消费 MQ 回写后调用。
     * 仅对仍处于 PENDING_REVIEW 的交易生效；具体推进语义见 {@link #applyRiskDecision}。
     */
    @Override
    public void handleRiskResult(RiskResultCommand result) {
        String txNo = result.getTxNo();
        Transaction tx = transactionMapper.selectOne(
                new LambdaQueryWrapper<Transaction>().eq(Transaction::getTxNo, txNo));
        if (tx == null) {
            log.error("handleRiskResult: 交易不存在, txNo={}", txNo);
            return;
        }
        if (!PENDING_REVIEW.name().equals(tx.getStatus())) {
            log.info("交易 {} 当前状态 {}，非 PENDING_REVIEW，跳过风控结果处理（可能已处理）", txNo, tx.getStatus());
            return;
        }
        applyRiskDecision(tx.getId(), txNo, tx.getFromAccountNo(), tx.getToAccountNo(),
                tx.getAmount(), result.getDecision(), toJsonFromResult(result));
    }

    /**
     * T21: 凭 txNo 查询交易状态（异步受理闭环，DB 为准）。
     */
    @Override
    public TransactionStatusResponse queryStatus(String txNo) {
        Transaction tx = transactionMapper.selectOne(
                new LambdaQueryWrapper<Transaction>().eq(Transaction::getTxNo, txNo));
        if (tx == null) {
            throw new IllegalArgumentException("交易不存在: " + txNo);
        }
        TransactionStatusResponse r = new TransactionStatusResponse();
        r.setTxNo(tx.getTxNo());
        r.setStatus(tx.getStatus());
        r.setFromAccountNo(tx.getFromAccountNo());
        r.setToAccountNo(tx.getToAccountNo());
        r.setAmount(tx.getAmount());
        r.setRiskResult(tx.getRiskResult());
        r.setFailReason(tx.getFailReason());
        r.setCompensationCount(tx.getCompensationCount());
        r.setCreateTime(tx.getCreateTime());
        r.setUpdateTime(tx.getUpdateTime());
        return r;
    }

    /**
     * T18: 条件 UPDATE 原子抢占状态（数据库 CAS）。affected=0 表示并发方已推进。
     * riskResult / failReason 非空时随状态一并落库。
     */
    private boolean claim(Long id, TransactionStatus from, TransactionStatus to,
                          String riskResult, String failReason) {
        LambdaUpdateWrapper<Transaction> w = new LambdaUpdateWrapper<Transaction>()
                .eq(Transaction::getId, id)
                .eq(Transaction::getStatus, from.name())
                .set(Transaction::getStatus, to.name());
        if (riskResult != null) {
            w.set(Transaction::getRiskResult, riskResult);
        }
        if (failReason != null) {
            w.set(Transaction::getFailReason, failReason);
        }
        boolean ok = transactionMapper.update(null, w) > 0;
        if (!ok) {
            log.info("状态抢占未命中: {}→{}, txId={}", from, to, id);
        }
        return ok;
    }

    /** T18: 从多个可能的前驱状态条件推进到目标态（用于失败回滚路径） */
    private void claimFromAny(Long id, String failReason, TransactionStatus to, TransactionStatus... froms) {
        for (TransactionStatus from : froms) {
            if (claim(id, from, to, null, failReason)) {
                return;
            }
        }
    }

    private String toJsonFromResult(RiskResultCommand result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            log.warn("风控结果序列化失败: {}", e.getMessage());
            return null;
        }
    }
}
