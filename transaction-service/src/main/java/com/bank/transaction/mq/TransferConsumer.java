package com.bank.transaction.mq;

import com.bank.transaction.dto.TransferCommand;
import com.bank.transaction.service.TransactionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 转账命令消费者（T7；T19 消费可靠性加固）。
 * 监听 transfer-commands 主题，收到消息后调用 TransactionService.executeTcc 执行 TCC 全流程。
 *
 * T19 异常分类：
 * - 反序列化失败 = 不可重试的毒消息 → 记日志后 ACK，不进重试/DLQ 循环；
 * - 业务异常（executeTcc 抢占前的瞬时故障，如 DB/规则引擎抖动）→ 上抛交给 RocketMQ
 *   原生重试，重试耗尽进入死信 %DLQ%transaction-consumer-group，配合 DLQ 堆积告警治理。
 *   TCC 阶段的失败已由 executeTcc 落入中间态（TRYING/CONFIRM_FAILED 等），
 *   重放消息被状态守卫幂等跳过，恢复由补偿任务负责。
 *
 * 注：不使用 ORDERLY——其消费失败会挂起整个队列原地重试，毒消息将阻塞同队列全部交易；
 * CONCURRENTLY + 生产端以 txNo 为消息 key + T18 状态机原子抢占（先抢状态再做资金动作）
 * 已保证同一笔交易的并发安全。
 */
@Component
@RocketMQMessageListener(topic = "transfer-commands", consumerGroup = "transaction-consumer-group")
public class TransferConsumer implements RocketMQListener<String> {

    private static final Logger log = LoggerFactory.getLogger(TransferConsumer.class);

    private final TransactionService transactionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TransferConsumer(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @Override
    public void onMessage(String payload) {
        TransferCommand cmd;
        try {
            cmd = objectMapper.readValue(payload, TransferCommand.class);
        } catch (Exception e) {
            log.error("转账命令反序列化失败(不可重试, 直接ACK), payload={}", payload, e);
            return;
        }
        // 可重试异常直接上抛（executeTcc 对 TCC 阶段失败自处理不上抛，仅抢占前瞬时异常会到达这里）
        transactionService.executeTcc(cmd);
    }
}
