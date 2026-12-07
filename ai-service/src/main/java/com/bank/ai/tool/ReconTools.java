package com.bank.ai.tool;

import com.bank.common.dto.DailyDiffDto;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Collections;
import java.util.List;

/**
 * 对账工具集。
 * 说明：与 RiskTools 一致，是"Agent 先直接调用工具预取事实"的模式，
 * @Tool 仅作语义标注与文档，并非 LLM 运行时 Function Calling 循环。
 * 数据来源是 transaction-service 的对账差异查询接口。
 *
 * 容错说明：transaction-service 不可用时返回空结果，
 * 由 ReconAgent 负责对外给出友好提示，不让异常穿透到用户。
 * T26: 注入 toolsRestTemplate（与 LLM 长超时模板分离）；URL 参数经 UriComponentsBuilder 编码。
 */
@Component
public class ReconTools {

    private final RestTemplate toolsRestTemplate;
    private final String reconServiceUrl;

    public ReconTools(@Qualifier("toolsRestTemplate") RestTemplate toolsRestTemplate,
                      @Value("${reconciliation.service.url:http://localhost:8082/api/reconciliation}") String reconServiceUrl) {
        this.toolsRestTemplate = toolsRestTemplate;
        this.reconServiceUrl = reconServiceUrl;
    }

    @Tool(description = "查询指定日期（yyyy-MM-dd）的全部对账差异，date 为空时查询当日；返回差异列表")
    public List<DailyDiffDto> queryDailyDiffs(
            @ToolParam(description = "对账日期，格式 yyyy-MM-dd，可为空表示当日") String date) {
        try {
            UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(reconServiceUrl + "/diffs");
            if (date != null && !date.isBlank()) {
                builder.queryParam("date", date);
            }
            DailyDiffDto[] result = toolsRestTemplate.getForObject(builder.toUriString(), DailyDiffDto[].class);
            return result == null ? Collections.emptyList() : List.of(result);
        } catch (RestClientException e) {
            return Collections.emptyList();
        }
    }
}
