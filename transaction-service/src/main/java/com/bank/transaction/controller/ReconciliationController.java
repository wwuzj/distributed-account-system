package com.bank.transaction.controller;

import com.bank.common.dto.ApiResult;
import com.bank.common.dto.DailyDiffDto;
import com.bank.transaction.service.ReconciliationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 对账接口
 */
@Tag(name = "对账管理", description = "本地交易流水与外部系统对账接口")
@RestController
@RequestMapping("/api/reconciliation")
public class ReconciliationController {

    private final ReconciliationService reconciliationService;

    public ReconciliationController(ReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @Operation(summary = "执行当日对账", description = "比对本地交易流水与外部系统流水，将差异写入 daily_diff 表（同日重跑幂等）")
    @PostMapping("/run")
    public ResponseEntity<ReconciliationService.ReconResult> runReconciliation() {
        ReconciliationService.ReconResult result = reconciliationService.runReconciliationToday();
        return ResponseEntity.ok(result);
    }

    /**
     * T30: 差异处理出口。body: {"confirmed": true|false, "handler": "操作人"}
     * confirmed=true 标记差异属实已线下处理；false 标记误报忽略。仅 PENDING 状态可处理。
     */
    @Operation(summary = "处理对账差异", description = "T30 差异出口：confirmed=true 差异属实已处理 / false 误报忽略；仅 PENDING 可处理")
    @PostMapping("/diffs/{id}/resolve")
    public ApiResult<Map<String, Object>> resolveDiff(@PathVariable("id") Long id,
                                                      @RequestBody @Valid ResolveRequest request) {
        boolean updated = reconciliationService.resolveDiff(id, request.isConfirmed(), request.getHandler());
        return ApiResult.ok(Map.of("id", id, "updated", updated));
    }

    public static class ResolveRequest {
        private boolean confirmed;
        @NotBlank(message = "处理人不能为空")
        private String handler;

        public boolean isConfirmed() { return confirmed; }
        public void setConfirmed(boolean confirmed) { this.confirmed = confirmed; }
        public String getHandler() { return handler; }
        public void setHandler(String handler) { this.handler = handler; }
    }

    @Operation(summary = "查询指定日期的对账差异", description = "供对账 Agent 通过 Function Calling 调用；date 不传默认当日")
    @GetMapping("/diffs")
    public ResponseEntity<List<DailyDiffDto>> queryDiffs(
            @RequestParam(value = "date", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate reconDate = date == null ? LocalDate.now() : date;
        return ResponseEntity.ok(reconciliationService.queryDiffsByDate(reconDate));
    }

    @Operation(summary = "查询单条对账差异详情", description = "供对账 Agent 通过 Function Calling 调用")
    @GetMapping("/diffs/{id}")
    public ResponseEntity<DailyDiffDto> queryDiffDetail(@PathVariable("id") Long id) {
        DailyDiffDto dto = reconciliationService.queryDiffById(id);
        return dto == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(dto);
    }
}
