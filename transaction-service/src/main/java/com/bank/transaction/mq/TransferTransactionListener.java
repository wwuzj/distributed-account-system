package com.bank.transaction.mq;

import com.bank.common.utils.MessagePayloads;
import com.bank.transaction.dto.TransferCommand;
import com.bank.transaction.entity.Transaction;
import com.bank.transaction.mapper.TransactionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;

/**
 * RocketMQ 事务消息监听器（T7；T17/T20 加固）。
 * 配合生产者 sendMessageInTransaction：半消息发往 broker 后，broker 回调本监听器的 executeLocalTransaction
 * 执行本地事务（落库 PROCESSING）。返回 COMMIT 后，消息才真正投递给消费者执行 TCC；
 * 返回 ROLLBACK 则丢弃半消息。checkLocalTransaction 在 broker 回查时确认本地事务结果。
 *
 * T17：落库捕获 uk_tx_no 唯一约束冲突，视为幂等命中返回 COMMIT（重复提交/回查重发场景），
 * 由消费者的状态守卫跳过重复执行。
 * T20：ROLLBACK 前必须打 error 日志 + 指标——否则用户已拿到受理号但交易凭空消失，
 * 且 Redis 幂等键残留 24h 阻止同 txNo 重试。
 */
@Component
@RocketMQTransactionListener(rocketMQTemplateBeanName = "rocketMQTemplate")
public class TransferTransactionListener implements RocketMQLocalTransactionListener {

    private static final Logger log = LoggerFactory.getLogger(TransferTransactionListener.class);

    private final TransactionMapper transactionMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Counter rollbackCounter;

    public TransferTransactionListener(TransactionMapper transactionMapper, MeterRegistry meterRegistry) {
        this.transactionMapper = transactionMapper;
        this.rollbackCounter = Counter.builder("transfer.halfmsg.rollback")
                .description("事务消息本地事务ROLLBACK次数(交易未落库,受理方已收到txNo)")
                .register(meterRegistry);
    }

    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message msg, Object arg) {
        try {
            TransferCommand cmd = objectMapper.readValue(MessagePayloads.asText(msg.getPayload()), TransferCommand.class);
            Transaction tx = new Transaction();
            tx.setTxNo(cmd.getTxNo());
            tx.setFromAccountNo(cmd.getFromAccountNo());
            tx.setToAccountNo(cmd.getToAccountNo());
            tx.setAmount(cmd.getAmount());
            tx.setStatus("PROCESSING");
            transactionMapper.insert(tx);
            return RocketMQLocalTransactionState.COMMIT;
        } catch (DuplicateKeyException e) {
            // T17: uk_tx_no 冲突 = 该 txNo 已落库（并发穿透/回查重发），幂等命中。
            // 提交半消息让消费者执行，消费者的状态守卫会因非 PROCESSING 状态跳过。
            log.warn("本地事务落库幂等命中(uk_tx_no 冲突), 视为 COMMIT, payload={}", msg.getPayload());
            return RocketMQLocalTransactionState.COMMIT;
        } catch (Exception e) {
            // T20: ROLLBACK 必须可见（日志 + 指标），受理侧检测到 ROLLBACK 后会删除幂等键允许重试
            rollbackCounter.increment();
            log.error("本地事务落库失败, 半消息 ROLLBACK, 交易将拒绝受理, payload={}", msg.getPayload(), e);
            return RocketMQLocalTransactionState.ROLLBACK;
        }
    }

    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message msg) {
        try {
            TransferCommand cmd = objectMapper.readValue(MessagePayloads.asText(msg.getPayload()), TransferCommand.class);
            Transaction tx = transactionMapper.selectOne(
                    new LambdaQueryWrapper<Transaction>().eq(Transaction::getTxNo, cmd.getTxNo()));
            return tx != null ? RocketMQLocalTransactionState.COMMIT
                    : RocketMQLocalTransactionState.ROLLBACK;
        } catch (Exception e) {
            log.error("事务消息回查失败, 返回 UNKNOWN 待下轮回查, payload={}", msg.getPayload(), e);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }
}
