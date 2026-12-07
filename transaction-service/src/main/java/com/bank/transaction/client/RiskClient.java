package com.bank.transaction.client;

import com.bank.common.dto.RiskAssessRequest;
import com.bank.common.dto.RiskAssessResponse;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * 风控服务客户端，调用 ai-service 的风控评估接口。
 *
 * T15 迁移至 Resilience4j @CircuitBreaker 托管熔断（线程安全，HALF_OPEN 单发探测），
 * 替换原手写 State 状态机（HALF_OPEN 非原子，并发下可能全部放行）。
 *
 * 降级决策由配置项 {@code ai.circuit-breaker.fallback-decision} 决定（T3）：
 * - MANUAL_REVIEW（默认）：风控不可用时转人工审核，而非静默放行，避免资金交易在无风控下裸奔；
 * - PASS：保持原行为，降级放行（仅在明确接受"无风控放行"风险时使用）；
 * - BLOCK：风控不可用时一律拦截。
 * 熔断参数由 yml 中 resilience4j.circuitbreaker.instances.riskService 控制。
 *
 * 可观测性（T9）：熔断打开次数、降级次数通过 Micrometer Counter 暴露。
 */
@Component
public class RiskClient {

    private static final Logger log = LoggerFactory.getLogger(RiskClient.class);
    private static final Set<String> VALID_FALLBACKS = Set.of("PASS", "MANUAL_REVIEW", "BLOCK");

    private final RestTemplate restTemplate;
    private final String aiServiceUrl;
    /** 降级决策：PASS | MANUAL_REVIEW | BLOCK，默认 MANUAL_REVIEW */
    private final String fallbackDecision;

    // T9: 可观测性
    private final MeterRegistry meterRegistry;
    private final Counter circuitOpenCounter;
    private final Counter fallbackCounter;

    public RiskClient(RestTemplate restTemplate,
                      MeterRegistry meterRegistry,
                      @Value("${ai.service.url:http://localhost:8083/api/agent}") String aiServiceUrl,
                      @Value("${ai.circuit-breaker.fallback-decision:MANUAL_REVIEW}") String fallbackDecision) {
        this.restTemplate = restTemplate;
        this.meterRegistry = meterRegistry;
        this.aiServiceUrl = aiServiceUrl;
        // T33: 删除从未使用的 failure-threshold/open-duration-millis 死参数——
        // 实际熔断阈值/冷却由 resilience4j 实例 riskService 控制（见 application.yml）
        this.fallbackDecision = VALID_FALLBACKS.contains(fallbackDecision) ? fallbackDecision : "MANUAL_REVIEW";
        this.circuitOpenCounter = Counter.builder("risk.circuit.breaker.open")
                .register(meterRegistry);
        this.fallbackCounter = Counter.builder("risk.fallback.count")
                .tag("decision", this.fallbackDecision)
                .register(meterRegistry);
    }

    /**
     * 风控评估（T15：Resilience4j 托管熔断）。
     * 调用异常/超时/熔断 OPEN 时进入 fallbackForAssess 降级。
     */
    @CircuitBreaker(name = "riskService", fallbackMethod = "fallbackForAssess")
    public RiskAssessResponse assess(String txNo, String fromAccountNo, String toAccountNo,
                                     BigDecimal amount, List<String> flags) {
        RiskAssessRequest req = new RiskAssessRequest();
        req.setTxNo(txNo);
        req.setFromAccountNo(fromAccountNo);
        req.setToAccountNo(toAccountNo);
        req.setAmount(amount);
        req.setFlags(flags);
        RiskAssessResponse resp = restTemplate.postForObject(
                aiServiceUrl + "/risk/assess", req, RiskAssessResponse.class);
        if (resp == null) {
            throw new RuntimeException("AI 返回为空");
        }
        return resp;
    }

    /**
     * 降级方法（T15）：熔断 OPEN（CallNotPermittedException）或调用异常时返回配置的决策。
     * 参数签名需与原方法一致 + 末尾 Throwable。
     */
    private RiskAssessResponse fallbackForAssess(String txNo, String fromAccountNo, String toAccountNo,
                                                BigDecimal amount, List<String> flags, Throwable t) {
        if (t instanceof CallNotPermittedException) {
            circuitOpenCounter.increment();   // T9: 熔断打开计数
            log.warn("风控熔断器 OPEN，降级决策={}, txNo={}", fallbackDecision, txNo);
        } else {
            log.warn("调用风控服务失败，降级决策={}, txNo={}, err={}", fallbackDecision, txNo, t.getMessage());
        }
        fallbackCounter.increment();   // T9: 风控降级计数
        RiskAssessResponse resp = new RiskAssessResponse();
        resp.setDecision(fallbackDecision);
        resp.setReason("风控不可用（" + t.getClass().getSimpleName() + "），决策=" + fallbackDecision);
        resp.setConfidence(0.0);
        resp.setRiskScore(0);
        resp.setFlags(List.of());
        return resp;
    }
}
