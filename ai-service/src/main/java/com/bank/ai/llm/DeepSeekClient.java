package com.bank.ai.llm;

import com.bank.ai.config.DeepSeekProperties;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DeepSeek LLM 客户端实现（OpenAI Chat Completions 兼容协议；T26 加固）。
 *
 * - 使用独立的 llmRestTemplate（连接 3s / 读 30s / 连接池），与内部工具短超时模板分离；
 * - 生成参数（temperature / max_tokens / response_format）全部来自配置，成本与输出可控；
 * - 响应解析防御性处理（null/类型不符抛明确异常），并统计 prompt/completion token 指标；
 * - @CircuitBreaker("deepseek")：LLM 持续故障时快速失败进入降级，不逐笔硬等 30s。
 *   刻意不加 @Retry——对已超时的生成请求盲目重试只会成倍拉长延迟与费用，
 *   恢复路径由熔断半开探测 + RiskAgent 降级策略承担。
 */
@Component
public class DeepSeekClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(DeepSeekClient.class);

    private final DeepSeekProperties properties;
    private final RestTemplate llmRestTemplate;
    private final Counter promptTokenCounter;
    private final Counter completionTokenCounter;
    private final Counter callCounter;

    public DeepSeekClient(DeepSeekProperties properties,
                          @Qualifier("llmRestTemplate") RestTemplate llmRestTemplate,
                          MeterRegistry meterRegistry) {
        this.properties = properties;
        this.llmRestTemplate = llmRestTemplate;
        this.promptTokenCounter = Counter.builder("llm.tokens")
                .tag("type", "prompt").description("LLM token 消耗").register(meterRegistry);
        this.completionTokenCounter = Counter.builder("llm.tokens")
                .tag("type", "completion").description("LLM token 消耗").register(meterRegistry);
        this.callCounter = Counter.builder("llm.calls")
                .description("LLM 调用次数").register(meterRegistry);
    }

    @Override
    public boolean isAvailable() {
        return properties.getApiKey() != null && !properties.getApiKey().isBlank();
    }

    @Override
    @CircuitBreaker(name = "deepseek")
    @SuppressWarnings("unchecked")
    public String chat(String systemPrompt, String userPrompt) {
        if (!isAvailable()) {
            throw new IllegalStateException("DeepSeek API Key 未配置，LLM 不可用");
        }
        callCounter.increment();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(properties.getApiKey());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getModel());
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ));
        body.put("temperature", properties.getTemperature());
        body.put("stream", false);
        if (properties.getMaxTokens() != null) {
            body.put("max_tokens", properties.getMaxTokens());
        }
        if (properties.getResponseFormat() != null && !properties.getResponseFormat().isBlank()) {
            body.put("response_format", Map.of("type", properties.getResponseFormat()));
        }

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

        Map<String, Object> response = llmRestTemplate.postForObject(
                properties.getBaseUrl() + "/chat/completions", entity, Map.class);

        if (response == null) {
            throw new IllegalStateException("DeepSeek 返回为空");
        }
        recordUsage(response);

        Object choicesObj = response.get("choices");
        if (!(choicesObj instanceof List<?> choices) || choices.isEmpty()) {
            throw new IllegalStateException("DeepSeek 返回缺少 choices");
        }
        if (!(choices.get(0) instanceof Map<?, ?> first) || !(first.get("message") instanceof Map<?, ?> message)) {
            throw new IllegalStateException("DeepSeek 返回缺少 message");
        }
        Object content = message.get("content");
        if (!(content instanceof String text) || text.isBlank()) {
            throw new IllegalStateException("DeepSeek 返回 content 为空");
        }
        return text;
    }

    /** T26: token 用量指标（成本可观测），best-effort 不影响主流程 */
    private void recordUsage(Map<String, Object> response) {
        try {
            if (response.get("usage") instanceof Map<?, ?> usage) {
                Object prompt = usage.get("prompt_tokens");
                Object completion = usage.get("completion_tokens");
                if (prompt instanceof Number p) {
                    promptTokenCounter.increment(p.doubleValue());
                }
                if (completion instanceof Number c) {
                    completionTokenCounter.increment(c.doubleValue());
                }
            }
        } catch (Exception e) {
            log.debug("token 用量统计失败: {}", e.getMessage());
        }
    }
}
