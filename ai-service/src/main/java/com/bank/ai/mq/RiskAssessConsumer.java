package com.bank.ai.mq;

import com.bank.ai.agent.RiskAgent;
import com.bank.ai.agent.model.RiskDecision;
import com.bank.ai.agent.model.TransactionInfo;
import com.bank.common.dto.RiskAssessCommand;
import com.bank.common.dto.RiskResultCommand;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * 风控评估命令消费者（任务2：异步风控化；T19 消费可靠性加固）。
 * 监听 risk-assess-commands 主题，收到 transaction-service 发来的中风险交易命令后，
 * 调用 RiskAgent 异步执行 LLM 评估，评估结果通过 risk-result-commands 主题回写。
 *
 * T19 异常分类：
 * - 反序列化失败 = 不可重试的毒消息 → 记日志后 ACK；
 * - 结果回写 MQ 失败（网络抖动等瞬时故障）→ 上抛交给 RocketMQ 重试，避免结果丢失导致
 *   交易在 transaction-service 侧停留 PENDING_REVIEW 被 5min 超时误杀。
 *   重放由消费侧幂等与对端 T18 状态守卫兜底，无重复副作用。
 * RiskAgent 内部已有降级策略（LLM 不可用返回降级决策），正常评估不会抛异常。
 */
@Component
@RocketMQMessageListener(topic = "risk-assess-commands", consumerGroup = "ai-risk-consumer-group")
public class RiskAssessConsumer implements RocketMQListener<String> {

    private static final Logger log = LoggerFactory.getLogger(RiskAssessConsumer.class);
    private static final String RESULT_TOPIC = "risk-result-commands";

    private final RiskAgent riskAgent;
    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RiskAssessConsumer(RiskAgent riskAgent, RocketMQTemplate rocketMQTemplate) {
        this.riskAgent = riskAgent;
        this.rocketMQTemplate = rocketMQTemplate;
    }

    @Override
    public void onMessage(String payload) {
        RiskAssessCommand cmd;
        try {
            cmd = objectMapper.readValue(payload, RiskAssessCommand.class);
        } catch (Exception e) {
            log.error("风控评估命令反序列化失败(不可重试, 直接ACK), payload={}", payload, e);
            return;
        }

        // 组装 TransactionInfo 供 RiskAgent 评估
        TransactionInfo txInfo = new TransactionInfo();
        txInfo.setTxNo(cmd.getTxNo());
        txInfo.setFromAccountNo(cmd.getFromAccountNo());
        txInfo.setToAccountNo(cmd.getToAccountNo());
        txInfo.setAmount(cmd.getAmount());

        // 调 LLM 综合分析（内部含降级策略，LLM 不可用时返回降级决策而非异常）
        RiskDecision decision = riskAgent.assess(txInfo, cmd.getFlags());

        // 组装回写结果
        RiskResultCommand result = new RiskResultCommand(
                cmd.getTxNo(),
                decision.getDecision(),
                decision.getReason(),
                decision.getConfidence(),
                decision.getRiskScore(),
                decision.getFlags());

        // 回写结果到 MQ（发送失败向上抛 → RocketMQ 重试，防止结果丢失）
        try {
            rocketMQTemplate.send(RESULT_TOPIC,
                    MessageBuilder.withPayload(objectMapper.writeValueAsString(result))
                            .setHeader(org.apache.rocketmq.spring.support.RocketMQHeaders.KEYS, cmd.getTxNo())
                            .build());
        } catch (Exception e) {
            log.error("风控结果回写 MQ 失败, 上抛等待重试, txNo={}", cmd.getTxNo(), e);
            throw new RuntimeException("风控结果回写失败: " + e.getMessage(), e);
        }
        log.info("风控评估完成并已回写, txNo={}, decision={}", cmd.getTxNo(), decision.getDecision());
    }
}
