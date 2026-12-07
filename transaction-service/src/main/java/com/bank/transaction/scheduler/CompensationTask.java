package com.bank.transaction.scheduler;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.bank.common.dto.RiskAssessCommand;
import com.bank.common.enums.TransactionStatus;
import com.bank.transaction.client.AccountClient;
import com.bank.transaction.entity.Transaction;
import com.bank.transaction.entity.TransactionLog;
import com.bank.transaction.mapper.TransactionMapper;
import com.bank.transaction.mapper.TransactionLogMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static com.bank.common.enums.TransactionStatus.CANCELLED;
import static com.bank.common.enums.TransactionStatus.CONFIRMED;
import static com.bank.common.enums.TransactionStatus.PROCESSING;
import static com.bank.common.enums.TransactionStatus.TRYING;

/**
 * TCC 补偿定时任务
 * 扫描长时间处于中间状态的交易，自动推进到终态。
 *
 * T4：无方法级 @Transactional（事务内远程 HTTP 是反模式），状态推进用单条短 update 立即提交。
 * T5：@SchedulerLock（ShedLock）保证多实例同一时刻仅一个实例执行补偿。
 * T9：补偿笔数 Micrometer Counter（按状态 tag）。
 * T18：所有推进改为"先 cancel/confirm 账户、后条件 UPDATE 抢状态"——条件 UPDATE 是数据库原子 CAS，
 * 与消费者/人工审核/风控回写并发推进时只有一方生效；状态值统一使用 {@link TransactionStatus} 枚举。
 * T19：补偿耗尽打独立指标 compensation.exhausted（此前仅 log.error，监控不可见）。
 * T21：CONFIRM_FAILED 补偿成功时补写一借一贷流水（原实现确认成功但流水缺失，会导致对账 SHORT 差异；
 * uk_tx_no_type 唯一约束保证重试/重放不重复写）。
 */
@Component
public class CompensationTask {

    private static final Logger log = LoggerFactory.getLogger(CompensationTask.class);
    private static final String RISK_ASSESS_TOPIC = "risk-assess-commands";

    private final TransactionMapper transactionMapper;
    private final TransactionLogMapper txLogMapper;
    private final AccountClient accountClient;
    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final int compensationDelayMinutes;
    private final int pendingReviewTimeoutMinutes;
    private final int asyncRiskTimeoutMinutes;
    private final int maxCompensationRetries;
    private final boolean asyncRiskRecheckEnabled;
    private final int batchSize;

    // T9: 可观测性
    private final MeterRegistry meterRegistry;

    public CompensationTask(TransactionMapper transactionMapper,
                            TransactionLogMapper txLogMapper,
                            AccountClient accountClient,
                            RocketMQTemplate rocketMQTemplate,
                            MeterRegistry meterRegistry,
                            @Value("${compensation.delay-minutes:5}") int compensationDelayMinutes,
                            @Value("${compensation.pending-review-timeout-minutes:1440}") int pendingReviewTimeoutMinutes,
                            @Value("${compensation.async-risk-timeout-minutes:5}") int asyncRiskTimeoutMinutes,
                            @Value("${compensation.max-retries:10}") int maxCompensationRetries,
                            @Value("${compensation.async-risk-recheck-enabled:true}") boolean asyncRiskRecheckEnabled,
                            @Value("${compensation.batch-size:200}") int batchSize) {
        this.transactionMapper = transactionMapper;
        this.txLogMapper = txLogMapper;
        this.accountClient = accountClient;
        this.rocketMQTemplate = rocketMQTemplate;
        this.meterRegistry = meterRegistry;
        this.compensationDelayMinutes = compensationDelayMinutes;
        this.pendingReviewTimeoutMinutes = pendingReviewTimeoutMinutes;
        this.asyncRiskTimeoutMinutes = asyncRiskTimeoutMinutes;
        this.maxCompensationRetries = maxCompensationRetries;
        this.asyncRiskRecheckEnabled = asyncRiskRecheckEnabled;
        this.batchSize = batchSize;
    }

    /**
     * 每分钟扫描一次：找出超过 delay 分钟仍处于中间状态的交易，推进到终态。
     */
    @Scheduled(fixedDelay = 60000)
    @SchedulerLock(name = "compensateStuckTransactions", lockAtMostFor = "70s", lockAtLeastFor = "60s")
    public void compensateStuckTransactions() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(compensationDelayMinutes);

        // 0. PROCESSING：交易落库后 TCC 未开始/进行中（覆盖"try 已冻结但状态未推进"的 crash 窗口悬挂）
        List<Transaction> processingTransactions =
                transactionMapper.selectStuckTransactions(PROCESSING.name(), threshold, batchSize);
        log.info("CompensationTask: 发现 {} 笔 PROCESSING 状态交易需要补偿", processingTransactions.size());
        countCompensation("PROCESSING", processingTransactions.size());
        for (Transaction tx : processingTransactions) {
            compensateProcessingTransaction(tx);
        }

        // 1. TRYING（Try 已开始，Confirm 未开始或已被回滚）→ 无条件 cancel 双账户
        List<Transaction> tryingTransactions =
                transactionMapper.selectStuckTransactions(TRYING.name(), threshold, batchSize);
        log.info("CompensationTask: 发现 {} 笔 TRYING 状态交易需要补偿", tryingTransactions.size());
        countCompensation("TRYING", tryingTransactions.size());
        for (Transaction tx : tryingTransactions) {
            compensateTryingTransaction(tx);
        }

        // 2. CONFIRM_FAILED（Confirm 已开始未完成）→ 幂等重试 confirm + 补写流水
        List<Transaction> confirmFailedTransactions =
                transactionMapper.selectStuckTransactions(TransactionStatus.CONFIRM_FAILED.name(), threshold, batchSize);
        log.info("CompensationTask: 发现 {} 笔 CONFIRM_FAILED 状态交易需要补偿", confirmFailedTransactions.size());
        countCompensation("CONFIRM_FAILED", confirmFailedTransactions.size());
        for (Transaction tx : confirmFailedTransactions) {
            compensateConfirmFailedTransaction(tx);
        }

        // 3. 异步风控超时 PENDING_REVIEW（LLM 未回写，5min 兜底自动取消）
        compensateAsyncRiskTimeout();

        // 4. 人工审核超时 PENDING_REVIEW（LLM 已回 MANUAL_REVIEW，24h 兜底自动取消 + 告警）
        compensatePendingReview();
    }

    /**
     * 问题5：补偿前检查重试次数，超限则转告警态不再补偿（T19 起带指标）。
     * @return true 表示已超限应跳过，false 表示可继续补偿
     */
    private boolean checkCompensationExhausted(Transaction tx) {
        int count = tx.getCompensationCount() == null ? 0 : tx.getCompensationCount();
        if (count >= maxCompensationRetries) {
            // T18: 条件更新，仅当状态未被并发方推进时才置告警态
            int affected = transactionMapper.update(null, new LambdaUpdateWrapper<Transaction>()
                    .eq(Transaction::getId, tx.getId())
                    .eq(Transaction::getStatus, tx.getStatus())
                    .set(Transaction::getStatus, TransactionStatus.COMPENSATION_EXHAUSTED.name())
                    .set(Transaction::getFailReason, "补偿次数达到上限(" + count + "), 需人工介入"));
            if (affected > 0) {
                Counter.builder("compensation.exhausted")
                        .description("补偿超限转人工的交易数")
                        .register(meterRegistry)
                        .increment();
                log.error("ALERT: 交易 {} 补偿次数已达上限({})，转为 COMPENSATION_EXHAUSTED 告警态，需人工介入",
                        tx.getTxNo(), count);
            }
            return true;
        }
        return false;
    }

    /**
     * 问题5：补偿失败时补偿计数 +1（setSql 直接累加，不消耗乐观锁 version）
     */
    private void incrementCompensationCount(String txNo) {
        transactionMapper.update(null, new LambdaUpdateWrapper<Transaction>()
                .eq(Transaction::getTxNo, txNo)
                .setSql("compensation_count = compensation_count + 1"));
    }

    /**
     * T18: 条件 UPDATE 抢占推进（数据库原子 CAS）。
     * @param expected 扫描时读到的状态；推进期间状态被并发方改变则 affected=0
     */
    private boolean advance(Transaction tx, TransactionStatus expected, TransactionStatus target, String failReason) {
        LambdaUpdateWrapper<Transaction> w = new LambdaUpdateWrapper<Transaction>()
                .eq(Transaction::getId, tx.getId())
                .eq(Transaction::getStatus, expected.name())
                .set(Transaction::getStatus, target.name());
        if (failReason != null) {
            w.set(Transaction::getFailReason, failReason);
        }
        return transactionMapper.update(null, w) > 0;
    }

    /**
     * 补偿 PROCESSING 状态的交易：无条件对双账户调 cancel
     * （有 FROZEN 则解冻，无记录则插 REDO 阻止迟到 Try，已终态直接 return）。
     */
    private void compensateProcessingTransaction(Transaction tx) {
        String txNo = tx.getTxNo();
        if (checkCompensationExhausted(tx)) {
            return;
        }
        log.info("Compensating PROCESSING tx: {}", txNo);
        try {
            accountClient.cancel(tx.getFromAccountNo(), txNo);
            accountClient.cancel(tx.getToAccountNo(), txNo);
            if (advance(tx, PROCESSING, CANCELLED, "PROCESSING超时补偿取消")) {
                log.info("Compensation: PROCESSING tx {} 已补偿为 CANCELLED", txNo);
            } else {
                log.warn("Compensation: PROCESSING tx {} 条件推进未命中，已被并发方处理，跳过", txNo);
            }
        } catch (Exception e) {
            log.error("Compensation failed for PROCESSING tx {}", txNo, e);
            incrementCompensationCount(txNo);
        }
    }

    /**
     * 补偿 TRYING 状态的交易：无条件 cancel 双账户（消除"探测后跳过 cancel"与迟到 Try 的竞态）。
     */
    private void compensateTryingTransaction(Transaction tx) {
        String txNo = tx.getTxNo();
        if (checkCompensationExhausted(tx)) {
            return;
        }
        log.info("Compensating TRYING tx: {}", txNo);
        try {
            accountClient.cancel(tx.getFromAccountNo(), txNo);
            accountClient.cancel(tx.getToAccountNo(), txNo);
            if (advance(tx, TRYING, CANCELLED, "TRYING超时补偿取消")) {
                log.info("Compensation: TRYING tx {} 已补偿为 CANCELLED", txNo);
            } else {
                log.warn("Compensation: TRYING tx {} 条件推进未命中，已被并发方处理，跳过", txNo);
            }
        } catch (Exception e) {
            log.error("Compensation failed for TRYING tx {}", txNo, e);
            incrementCompensationCount(txNo);
        }
    }

    /**
     * 补偿 CONFIRM_FAILED 状态的交易：幂等重试 Confirm + 补写流水（T21），
     * 全部成功后条件推进 CONFIRMED。
     */
    private void compensateConfirmFailedTransaction(Transaction tx) {
        String txNo = tx.getTxNo();
        if (checkCompensationExhausted(tx)) {
            return;
        }
        String fromAccountNo = tx.getFromAccountNo();
        String toAccountNo = tx.getToAccountNo();
        log.info("Compensating CONFIRM_FAILED tx: {}", txNo);

        try {
            accountClient.confirm(fromAccountNo, txNo);
            log.info("Compensation: Confirmed from account {} for tx {}", fromAccountNo, txNo);
            accountClient.confirm(toAccountNo, txNo);
            log.info("Compensation: Confirmed to account {} for tx {}", toAccountNo, txNo);
            // T21: 确认成功必须补写流水（唯一约束 + 捕获冲突保证幂等），否则对账出现 SHORT 差异
            writeTransactionLogs(txNo, fromAccountNo, toAccountNo, tx.getAmount());
            if (advance(tx, TransactionStatus.CONFIRM_FAILED, CONFIRMED, null)) {
                log.info("Compensation: CONFIRM_FAILED tx {} 已补偿为 CONFIRMED", txNo);
            } else {
                log.warn("Compensation: CONFIRM_FAILED tx {} 条件推进未命中，已被并发方处理，跳过", txNo);
            }
        } catch (Exception e) {
            log.error("Compensation failed for CONFIRM_FAILED tx {}", txNo, e);
            incrementCompensationCount(txNo);
        }
    }

    /**
     * 补偿异步风控超时 PENDING_REVIEW 交易（T27 改进）：
     * PENDING_REVIEW 且 riskResult 为空（LLM 未回写）超过 asyncRiskTimeoutMinutes（默认5min）。
     * T27: 首次超时不再"一刀切取消"——先重发一次评估命令（带原始 flags）并重置窗口，
     * 仍无结果才取消。慢 LLM 的合法交易不再被假杀。compensation_count 复用作重发标记（0=未重发过）。
     * 与人工审核超时区分：riskResult IS NULL = LLM 没回（5min）；NOT NULL = 回了 MANUAL_REVIEW 等人工（24h）。
     */
    private void compensateAsyncRiskTimeout() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(asyncRiskTimeoutMinutes);
        List<Transaction> pending = transactionMapper.selectAsyncRiskTimeout(threshold);
        log.info("CompensationTask: 发现 {} 笔异步风控超时 PENDING_REVIEW 交易需处理", pending.size());
        countCompensation("ASYNC_RISK_TIMEOUT", pending.size());
        for (Transaction tx : pending) {
            String txNo = tx.getTxNo();
            if (checkCompensationExhausted(tx)) {
                continue;
            }
            int attempts = tx.getCompensationCount() == null ? 0 : tx.getCompensationCount();
            if (asyncRiskRecheckEnabled && attempts == 0 && resendRiskAssess(tx)) {
                continue;
            }
            try {
                accountClient.cancel(tx.getFromAccountNo(), txNo);
                accountClient.cancel(tx.getToAccountNo(), txNo);
                if (advance(tx, TransactionStatus.PENDING_REVIEW, CANCELLED, "异步风控超时(LLM未回写)自动取消")) {
                    log.warn("ALERT: 异步风控超时 PENDING_REVIEW 交易 {} 已自动取消，请检查 MQ 链路与 ai-service", txNo);
                } else {
                    log.warn("Compensation: 异步风控超时 tx {} 条件推进未命中，已被并发方处理，跳过", txNo);
                }
            } catch (Exception e) {
                log.error("Compensation failed for 异步风控超时 tx {}", txNo, e);
                incrementCompensationCount(txNo);
            }
        }
    }

    /**
     * T27: 重发一次异步风控评估命令（还原原始 flags），刷新 risk_sent_time 重置超时窗口。
     * @return true=重发成功等待下一窗口；false=重发失败（本轮转入取消）
     */
    private boolean resendRiskAssess(Transaction tx) {
        String txNo = tx.getTxNo();
        try {
            List<String> flags = tx.getRiskFlags() == null || tx.getRiskFlags().isBlank()
                    ? List.of()
                    : List.of(tx.getRiskFlags().split(","));
            RiskAssessCommand cmd = new RiskAssessCommand(
                    txNo, tx.getFromAccountNo(), tx.getToAccountNo(), tx.getAmount(), flags);
            rocketMQTemplate.send(RISK_ASSESS_TOPIC,
                    MessageBuilder.withPayload(objectMapper.writeValueAsString(cmd))
                            .setHeader(RocketMQHeaders.KEYS, txNo)
                            .build());
            transactionMapper.update(null, new LambdaUpdateWrapper<Transaction>()
                    .eq(Transaction::getId, tx.getId())
                    .eq(Transaction::getStatus, TransactionStatus.PENDING_REVIEW.name())
                    .set(Transaction::getRiskSentTime, LocalDateTime.now()));
            incrementCompensationCount(txNo);
            log.warn("异步风控超时, 已重发评估命令等待下一窗口, txNo={}", txNo);
            return true;
        } catch (Exception e) {
            log.error("异步风控评估命令重发失败, 本轮转入取消, txNo={}", txNo, e);
            return false;
        }
    }

    /**
     * 补偿超时 PENDING_REVIEW 交易（T6 兜底）：人工审核长期未处理时自动 Cancel 解冻资金 + 告警。
     */
    private void compensatePendingReview() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(pendingReviewTimeoutMinutes);
        List<Transaction> pending = transactionMapper.selectManualReviewTimeout(threshold);
        log.info("CompensationTask: 发现 {} 笔超时 PENDING_REVIEW 交易需自动取消", pending.size());
        countCompensation("PENDING_REVIEW", pending.size());
        for (Transaction tx : pending) {
            String txNo = tx.getTxNo();
            if (checkCompensationExhausted(tx)) {
                continue;
            }
            try {
                accountClient.cancel(tx.getFromAccountNo(), txNo);
                accountClient.cancel(tx.getToAccountNo(), txNo);
                if (advance(tx, TransactionStatus.PENDING_REVIEW, CANCELLED, "人工审核超时自动取消")) {
                    log.warn("ALERT: 超时 PENDING_REVIEW 交易 {} 已自动取消(解冻资金)，请人工复核是否误杀", txNo);
                } else {
                    log.warn("Compensation: PENDING_REVIEW tx {} 条件推进未命中，已被并发方处理，跳过", txNo);
                }
            } catch (Exception e) {
                log.error("Compensation failed for PENDING_REVIEW tx {}", txNo, e);
                incrementCompensationCount(txNo);
            }
        }
    }

    /**
     * T21: 确认补偿成功后补写一借一贷流水；(tx_no,type) 唯一约束 + 捕获冲突保证重试不重复写。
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

    /**
     * T9: 记录补偿笔数指标（按状态 tag）
     */
    private void countCompensation(String state, int n) {
        if (n <= 0) return;
        Counter.builder("compensation.transactions")
                .tag("state", state)
                .register(meterRegistry)
                .increment(n);
    }
}
