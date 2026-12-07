package com.bank.transaction.service;

import com.bank.common.dto.RiskResultCommand;
import com.bank.transaction.dto.TransactionStatusResponse;
import com.bank.transaction.dto.TransferCommand;
import java.math.BigDecimal;

public interface TransactionService {

    /**
     * 受理转账（T7 改为异步）。
     * @return 受理流水号 txNo（异步执行，调用方凭此查询最终状态）
     */
    String transfer(String txNo, String fromAccountNo, String toAccountNo, BigDecimal amount);

    /**
     * 执行 TCC 全流程（T7）：由 MQ 消费者调用。
     * 交易记录已由事务消息监听器落库(PROCESSING)；T18 起入口做状态守卫+原子抢占，
     * 重复投递直接跳过，失败落入中间态由补偿定时任务(T4-T6)兜底重试。
     */
    void executeTcc(TransferCommand cmd);

    /**
     * 处理异步风控评估结果（任务2）：由 RiskResultConsumer 消费 MQ 回写结果后调用。
     * 仅对 PENDING_REVIEW 交易生效：PASS->Confirm, BLOCK->Cancel+BLOCKED, MANUAL_REVIEW->保持等待人工。
     */
    void handleRiskResult(RiskResultCommand result);

    /**
     * 人工审核 PENDING_REVIEW 交易（T6）
     * @param txNo    交易流水号
     * @param approved true=通过并 Confirm，false=拒绝并 Cancel
     * @param reviewer 审核人（审计用）
     */
    void reviewTransaction(String txNo, boolean approved, String reviewer);

    /**
     * 凭 txNo 查询交易状态（T21，异步受理闭环）。
     * @throws IllegalArgumentException 交易不存在
     */
    TransactionStatusResponse queryStatus(String txNo);
}

