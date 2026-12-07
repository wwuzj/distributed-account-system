package com.bank.transaction.mq;

import com.bank.common.dto.RiskResultCommand;
import com.bank.transaction.service.TransactionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 风控结果消费者（任务2：异步风控化；T19 消费可靠性加固）。
 * 监听 risk-result-commands 主题，接收 ai-service 回写的 LLM 评估结果，
 * 调用 TransactionService.handleRiskResult 推进 PENDING_REVIEW 交易至终态。
 *
 * T19 异常分类：反序列化失败（毒消息）记日志 ACK；处理异常上抛走 RocketMQ 重试→死信，
 * 避免"结果丢失 → 交易停留 PENDING_REVIEW → 5min 超时被误杀"。
 * 状态并发安全由 T18 先抢状态保证，重放对已终态交易无副作用（状态守卫跳过）。
 */
@Component
@RocketMQMessageListener(topic = "risk-result-commands", consumerGroup = "tx-risk-result-consumer-group")
public class RiskResultConsumer implements RocketMQListener<String> {

    private static final Logger log = LoggerFactory.getLogger(RiskResultConsumer.class);

    private final TransactionService transactionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RiskResultConsumer(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @Override
    public void onMessage(String payload) {
        RiskResultCommand result;
        try {
            result = objectMapper.readValue(payload, RiskResultCommand.class);
        } catch (Exception e) {
            log.error("风控结果反序列化失败(不可重试, 直接ACK), payload={}", payload, e);
            return;
        }
        transactionService.handleRiskResult(result);
    }
}
