package com.bank.ai.tool;

import com.bank.common.dto.TransactionSummary;
import com.bank.common.enums.RiskFlag;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

/**
 * 风控事实工具集。
 * 说明：当前是"Agent 先直接调用工具预取事实、再拼 prompt 交给 LLM 出结论"的模式，
 * 并非 LLM 运行时自主决定调用工具的 Function Calling 循环；@Tool 仅作语义标注与文档。
 *
 * T24 关键约束：工具失败必须抛 {@link RiskToolUnavailableException} 而不是返回空列表/0——
 * 空历史/账龄 0 会被 @Cacheable 当成事实缓存 1~10 分钟，期间所有风控评估都建立在伪事实上
 * （高频漏判、新账户误判）。Spring Cache 对异常不缓存，RiskAgent 捕获后在 prompt 中声明数据缺失。
 * 降级事件打 risk.tool.degrade 指标（按工具 tag），风控"变瞎"必须可见。
 */
@Component
public class RiskTools {

    private final RestTemplate toolsRestTemplate;
    private final String transactionServiceUrl;
    private final Counter historyDegradeCounter;
    private final Counter ageDegradeCounter;

    public RiskTools(@Qualifier("toolsRestTemplate") RestTemplate toolsRestTemplate,
                     @Value("${transaction.service.url:http://localhost:8082/api/transactions}") String transactionServiceUrl,
                     MeterRegistry meterRegistry) {
        this.toolsRestTemplate = toolsRestTemplate;
        this.transactionServiceUrl = transactionServiceUrl;
        this.historyDegradeCounter = Counter.builder("risk.tool.degrade")
                .tag("tool", "txHistory").description("风控工具降级次数").register(meterRegistry);
        this.ageDegradeCounter = Counter.builder("risk.tool.degrade")
                .tag("tool", "accountAge").description("风控工具降级次数").register(meterRegistry);
    }

    @Tool(description = "查询某账户过去 N 小时的交易记录，用于判断交易频率与对手方集中度")
    @Cacheable(value = "txHistory", key = "#accountNo + ':' + #hours")
    public List<TransactionSummary> queryTransactionHistory(
            @ToolParam(description = "账户号") String accountNo,
            @ToolParam(description = "过去多少小时") int hours) {
        try {
            TransactionSummary[] result = toolsRestTemplate.getForObject(
                    UriComponentsBuilder.fromHttpUrl(transactionServiceUrl + "/history")
                            .queryParam("accountNo", accountNo)
                            .queryParam("hours", hours)
                            .toUriString(),
                    TransactionSummary[].class);
            return result == null ? Collections.emptyList() : List.of(result);
        } catch (RestClientException e) {
            historyDegradeCounter.increment();
            throw new RiskToolUnavailableException("历史交易查询不可用: " + e.getMessage(), e);
        }
    }

    @Tool(description = "查询账户开户至今的天数，账龄过短通常风险更高")
    @Cacheable(value = "accountAge", key = "#accountNo")
    public long queryAccountAge(
            @ToolParam(description = "账户号") String accountNo) {
        try {
            Long days = toolsRestTemplate.getForObject(
                    UriComponentsBuilder.fromHttpUrl(transactionServiceUrl + "/account-age")
                            .queryParam("accountNo", accountNo)
                            .toUriString(),
                    Long.class);
            if (days == null) {
                throw new RiskToolUnavailableException("账龄查询返回空", null);
            }
            return days;
        } catch (RestClientException e) {
            ageDegradeCounter.increment();
            throw new RiskToolUnavailableException("账龄查询不可用: " + e.getMessage(), e);
        }
    }

    @Tool(description = "根据规则引擎命中的 flags 计算风险分（0-100），分越高越危险")
    public int calculateRiskScore(
            @ToolParam(description = "规则命中标记列表，如 HIGH_AMOUNT、HIGH_FREQ、BLACKLIST") List<String> flags) {
        return RiskFlag.calculateScore(flags);
    }

    /**
     * 内部辅助：将金额转字符串，避免 LLM 对 BigDecimal 处理偏差
     */
    public static String formatAmount(BigDecimal amount) {
        return amount == null ? "0" : amount.toPlainString();
    }
}
