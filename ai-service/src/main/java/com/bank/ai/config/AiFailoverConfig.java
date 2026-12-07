package com.bank.ai.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * AI 降级策略配置（T26 清理）。
 *
 * 区分两类异常的降级方向：
 * - 超时 / 网络不可用：LLM 没能给出意见，按"低打扰"原则降级放行（PASS），
 *   但黑名单等规则硬命中仍由 RiskAgent 安全兜底，不会被放过。
 * - 输出格式非法（解析失败）：LLM 给了意见但不可信，按"高谨慎"原则转人工（MANUAL_REVIEW）。
 *
 * T26：删除从未被代码引用的 timeout-millis 死配置（超时已由 llmRestTemplate 的读超时承担）；
 * 启动时校验降级决策必须是合法枚举，配置拼错 fail-fast 而非产出非法 decision 下发。
 */
@Configuration
@ConfigurationProperties(prefix = "ai.failover")
public class AiFailoverConfig {

    private static final Set<String> VALID_DECISIONS = Set.of("PASS", "MANUAL_REVIEW", "BLOCK");

    /** 超时 / LLM 不可用时的降级决策 */
    private String timeoutDecision = "PASS";

    /** LLM 返回内容解析失败时的降级决策 */
    private String parseFailureDecision = "MANUAL_REVIEW";

    @PostConstruct
    void validate() {
        requireValid(timeoutDecision, "ai.failover.timeout-decision");
        requireValid(parseFailureDecision, "ai.failover.parse-failure-decision");
    }

    private void requireValid(String decision, String key) {
        if (decision == null || !VALID_DECISIONS.contains(decision)) {
            throw new IllegalStateException(key + " 必须是 PASS/MANUAL_REVIEW/BLOCK 之一, 当前: " + decision);
        }
    }

    public String getTimeoutDecision() { return timeoutDecision; }
    public void setTimeoutDecision(String timeoutDecision) { this.timeoutDecision = timeoutDecision; }

    public String getParseFailureDecision() { return parseFailureDecision; }
    public void setParseFailureDecision(String parseFailureDecision) { this.parseFailureDecision = parseFailureDecision; }
}
