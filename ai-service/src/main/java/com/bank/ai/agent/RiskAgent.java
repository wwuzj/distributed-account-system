package com.bank.ai.agent;

import com.bank.ai.agent.model.RiskDecision;
import com.bank.ai.agent.model.TransactionInfo;
import com.bank.ai.config.AiFailoverConfig;
import com.bank.ai.llm.LlmClient;
import com.bank.ai.tool.RiskTools;
import com.bank.common.dto.TransactionSummary;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 风控 Agent（T24/T26 加固）
 *
 * 流程：
 * 1. 通过工具收集事实：历史交易、账龄、风险分（工具失败时在 prompt 中声明"数据不可用"，不伪装成空事实）
 * 2. 组装 prompt，交给 LLM 综合推理，输出结构化 JSON
 * 3. 解析为 RiskDecision，并对结构化结果做格式校验
 * 4. 不同失败场景采用不同降级方向：
 *    - LLM 不可用 / 超时 / 网络异常 / 熔断开启 -> 按 timeoutDecision 降级（默认 PASS）
 *    - LLM 输出解析失败 / 格式非法 -> 按 parseFailureDecision 降级（默认 MANUAL_REVIEW）
 *    - 任何降级路径下，命中黑名单或风险分>=80 仍强制 BLOCK，避免高风险被放过
 *
 * 缓存策略（T26）：
 * - 仅缓存 LLM 正常返回的决策；降级决策（fallback=true）不缓存，LLM 恢复后即用真实结果；
 * - 同 key 并发未命中用锁条带单飞（single-flight），避免缓存击穿时并发重复打 LLM；
 * - TTL 可配（ai.decision-cache-ttl-seconds，默认 300）。
 */
@Service
public class RiskAgent {

    private static final Logger log = LoggerFactory.getLogger(RiskAgent.class);

    private static final Set<String> VALID_DECISIONS = Set.of("PASS", "MANUAL_REVIEW", "BLOCK");

    private static final String SYSTEM_PROMPT = """
            你是一名专业的银行风控分析师。
            你会收到一笔被规则引擎标记的交易，以及通过工具查询到的事实数据。
            请仅基于提供的事实进行分析，不要编造数据。事实标注"暂不可用"的字段不要臆测。
            必须只返回一个 JSON 对象，格式如下：
            {"decision":"PASS|MANUAL_REVIEW|BLOCK","reason":"简要理由","confidence":0.0-1.0,"riskScore":0-100}
            判定参考：
            - 命中 BLACKLIST，或风险分>=80 -> BLOCK
            - 风险分 40-79 -> MANUAL_REVIEW
            - 风险分 < 40 -> PASS
            """;

    private final LlmClient llmClient;
    private final RiskTools riskTools;
    private final AiFailoverConfig failoverConfig;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration decisionCacheTtl;

    /** T26: 缓存单飞锁条带（key 数量 = 账户×flags×金额桶，规模有限，无需淘汰） */
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();

    public RiskAgent(LlmClient llmClient, RiskTools riskTools, AiFailoverConfig failoverConfig,
                     StringRedisTemplate stringRedisTemplate,
                     @Value("${ai.decision-cache-ttl-seconds:300}") long decisionCacheTtlSeconds) {
        this.llmClient = llmClient;
        this.riskTools = riskTools;
        this.failoverConfig = failoverConfig;
        this.stringRedisTemplate = stringRedisTemplate;
        this.decisionCacheTtl = Duration.ofSeconds(decisionCacheTtlSeconds);
        this.objectMapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public RiskDecision assess(TransactionInfo tx, List<String> flags) {
        // T26: flags 统一判空（MQ 路径可能透传 null，原实现兜底路径 flags.contains 会 NPE）
        List<String> safeFlags = flags == null ? List.of() : flags;
        String cacheKey = buildDecisionCacheKey(tx.getFromAccountNo(), safeFlags, tx.getAmount());

        RiskDecision cached = readCache(cacheKey, tx.getTxNo());
        if (cached != null) {
            return cached;
        }

        // T26: 同 key 单飞——并发未命中时只有一个线程调 LLM，其余等锁后二次读缓存
        Object lock = keyLocks.computeIfAbsent(cacheKey, k -> new Object());
        synchronized (lock) {
            cached = readCache(cacheKey, tx.getTxNo());
            if (cached != null) {
                return cached;
            }
            RiskDecision decision = doAssess(tx, safeFlags);
            if (!decision.isFallback()) {
                writeCache(cacheKey, decision);
            }
            return decision;
        }
    }

    private RiskDecision readCache(String cacheKey, String txNo) {
        try {
            String cachedJson = stringRedisTemplate.opsForValue().get(cacheKey);
            if (cachedJson != null) {
                RiskDecision cachedDecision = objectMapper.readValue(cachedJson, RiskDecision.class);
                log.info("风控决策缓存命中, txNo={}, key={}", txNo, cacheKey);
                return cachedDecision;
            }
        } catch (Exception e) {
            log.warn("决策缓存读取失败, key={}, err={}", cacheKey, e.getMessage());
        }
        return null;
    }

    private void writeCache(String cacheKey, RiskDecision decision) {
        try {
            stringRedisTemplate.opsForValue().set(cacheKey,
                    objectMapper.writeValueAsString(decision), decisionCacheTtl);
        } catch (Exception e) {
            log.warn("决策缓存写入失败, key={}, err={}", cacheKey, e.getMessage());
        }
    }

    /**
     * 构建决策缓存 key：账户 + flags（排序） + 金额区间分桶
     */
    private String buildDecisionCacheKey(String fromAccountNo, List<String> flags, BigDecimal amount) {
        String flagsKey = flags.isEmpty()
                ? "none"
                : flags.stream().sorted().collect(Collectors.joining(","));
        return "riskDecision:" + fromAccountNo + ":" + flagsKey + ":" + bucketAmount(amount);
    }

    /**
     * 金额按区间分桶，避免每笔不同金额都 cache miss
     */
    private String bucketAmount(BigDecimal amount) {
        if (amount == null) return "UNKNOWN";
        if (amount.compareTo(new BigDecimal("1000")) <= 0) return "LOW";
        if (amount.compareTo(new BigDecimal("5000")) <= 0) return "MID";
        return "HIGH";
    }

    private RiskDecision doAssess(TransactionInfo tx, List<String> flags) {
        // 1. 调用工具收集事实（T24：失败不伪装成空事实——在 prompt 中声明数据不可用）
        int riskScore = riskTools.calculateRiskScore(flags);
        Long accountAge = null;
        Integer recentCount = null;
        try {
            accountAge = riskTools.queryAccountAge(tx.getFromAccountNo());
        } catch (Exception e) {
            log.warn("账龄查询不可用, prompt 将声明数据缺失, txNo={}, err={}", tx.getTxNo(), e.getMessage());
        }
        try {
            List<TransactionSummary> history = riskTools.queryTransactionHistory(tx.getFromAccountNo(), 1);
            recentCount = history.size();
        } catch (Exception e) {
            log.warn("历史交易查询不可用, prompt 将声明数据缺失, txNo={}, err={}", tx.getTxNo(), e.getMessage());
        }

        // 2. LLM 不可用（含熔断开启抛 CallNotPermittedException）时按超时方向降级
        if (!llmClient.isAvailable()) {
            log.info("LLM 不可用，使用降级决策, txNo={}", tx.getTxNo());
            return timeoutFallback(flags, riskScore);
        }

        // 3. 调 LLM：调用失败（超时/网络/熔断）一律按超时方向降级
        String content;
        try {
            String userPrompt = buildUserPrompt(tx, flags, riskScore, accountAge, recentCount);
            content = llmClient.chat(SYSTEM_PROMPT, userPrompt);
        } catch (Exception e) {
            log.warn("LLM 调用失败（超时/网络/熔断），按超时降级, txNo={}, err={}", tx.getTxNo(), e.getMessage());
            return timeoutFallback(flags, riskScore);
        }

        // 4. 解析 + 结构化校验：失败则转人工
        try {
            RiskDecision decision = parse(content);
            validate(decision);
            if (decision.getFlags().isEmpty()) {
                decision.setFlags(flags);
            }
            // T26: 风险分取规则分下限（单调不降），替代原"==0 才覆盖"的猜测式修补——
            // LLM 打分可以比规则分宽松，但不能低于规则引擎已经确认的风险
            if (decision.getRiskScore() < riskScore) {
                decision.setRiskScore(riskScore);
            }
            return decision;
        } catch (Exception e) {
            log.warn("LLM 输出解析或格式校验失败，转人工降级, txNo={}, err={}", tx.getTxNo(), e.getMessage());
            return parseFailureFallback(flags, riskScore);
        }
    }

    private String buildUserPrompt(TransactionInfo tx, List<String> flags,
                                   int riskScore, Long accountAge, Integer recentCount) {
        // T24: 工具失败时明确声明"暂不可用"，LLM 不得臆测该字段
        String ageNote = accountAge == null ? "暂不可用（数据降级，请勿臆测）" : String.valueOf(accountAge);
        String countNote = recentCount == null ? "暂不可用（数据降级，请勿臆测）" : String.valueOf(recentCount);
        return """
                交易信息：
                - 交易号：%s
                - 出金账户：%s
                - 入金账户：%s
                - 金额：%s
                事实数据：
                - 规则命中：%s
                - 风险分：%d
                - 出金账户账龄(天)：%s
                - 出金账户近1小时交易笔数：%s
                请给出风控决策 JSON。
                """.formatted(
                tx.getTxNo(), tx.getFromAccountNo(), tx.getToAccountNo(),
                RiskTools.formatAmount(tx.getAmount()),
                flags, riskScore, ageNote, countNote);
    }

    private RiskDecision parse(String content) throws Exception {
        String json = extractJson(content);
        return objectMapper.readValue(json, RiskDecision.class);
    }

    /**
     * 结构化输出校验（JSON Schema 思想）：
     * decision 必须为合法枚举，riskScore 0-100，confidence 0.0-1.0。
     * 任一不满足即视为输出不可信。
     */
    private void validate(RiskDecision decision) {
        if (decision.getDecision() == null || !VALID_DECISIONS.contains(decision.getDecision())) {
            throw new IllegalArgumentException("decision 非法: " + (decision.getDecision()));
        }
        if (decision.getRiskScore() < 0 || decision.getRiskScore() > 100) {
            throw new IllegalArgumentException("riskScore 越界: " + decision.getRiskScore());
        }
        if (decision.getConfidence() < 0.0 || decision.getConfidence() > 1.0) {
            throw new IllegalArgumentException("confidence 越界: " + decision.getConfidence());
        }
    }

    /**
     * 从 LLM 返回中提取 JSON 片段（容忍 ```json 包裹或前后多余文字）。
     * 配合 response_format=json_object 后此路径仅作兜底。
     */
    private String extractJson(String content) {
        if (content == null) {
            throw new IllegalArgumentException("LLM 返回为空");
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end < 0 || end < start) {
            throw new IllegalArgumentException("LLM 返回不含 JSON");
        }
        return content.substring(start, end + 1);
    }

    /**
     * 超时 / LLM 不可用 / 熔断开启降级：默认放行（低打扰），但黑名单或极高分仍强制拦截。
     */
    private RiskDecision timeoutFallback(List<String> flags, int riskScore) {
        return fallbackWithBackstop(flags, riskScore, failoverConfig.getTimeoutDecision(),
                "LLM 超时或不可用，降级判定");
    }

    /**
     * 解析失败降级：默认转人工（高谨慎），黑名单或极高分仍强制拦截。
     */
    private RiskDecision parseFailureFallback(List<String> flags, int riskScore) {
        return fallbackWithBackstop(flags, riskScore, failoverConfig.getParseFailureDecision(),
                "LLM 输出格式非法，降级判定");
    }

    /**
     * 统一降级 + 安全兜底：无论默认降级方向是什么，
     * 命中黑名单或风险分>=80 一律 BLOCK，确保高风险不被放过。
     * 降级决策标记 fallback=true，不进缓存。
     */
    private RiskDecision fallbackWithBackstop(List<String> flags, int riskScore,
                                              String defaultDecision, String reasonPrefix) {
        String decision;
        String reason;
        if (flags.contains("BLACKLIST") || riskScore >= 80) {
            decision = "BLOCK";
            reason = reasonPrefix + "：命中黑名单或风险分过高，强制拦截";
        } else {
            decision = defaultDecision;
            reason = reasonPrefix + "：默认按 " + defaultDecision + " 处理";
        }
        RiskDecision result = RiskDecision.of(decision, reason, 0.5);
        result.setRiskScore(riskScore);
        result.setFlags(flags);
        result.setFallback(true);
        return result;
    }
}
