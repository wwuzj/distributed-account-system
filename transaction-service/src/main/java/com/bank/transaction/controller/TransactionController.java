package com.bank.transaction.controller;

import com.bank.common.dto.AccountResponse;
import com.bank.common.dto.ApiResult;
import com.bank.common.dto.TransferRequest;
import com.bank.common.dto.TransactionSummary;
import com.bank.transaction.client.AccountClient;
import com.bank.transaction.dto.ReviewRequest;
import com.bank.transaction.dto.TransactionStatusResponse;
import com.bank.transaction.entity.TransactionLog;
import com.bank.transaction.mapper.TransactionLogMapper;
import com.bank.transaction.service.TransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Tag(name = "交易管理", description = "跨账户 TCC 转账接口")
@RestController
@RequestMapping("/api/transactions")
@Validated
public class TransactionController {

    private static final Logger log = LoggerFactory.getLogger(TransactionController.class);

    private final TransactionService transactionService;
    private final AccountClient accountClient;
    private final TransactionLogMapper transactionLogMapper;

    public TransactionController(TransactionService transactionService,
                                 AccountClient accountClient,
                                 TransactionLogMapper transactionLogMapper) {
        this.transactionService = transactionService;
        this.accountClient = accountClient;
        this.transactionLogMapper = transactionLogMapper;
    }

    @Operation(summary = "发起转账", description = "异步受理 TCC 转账：仅校验+幂等+发事务消息，立即返回受理 txNo；TCC 由消费者异步执行，凭 txNo 查询终态")
    @PostMapping("/transfer")
    public ApiResult<String> transfer(@RequestBody @Valid TransferRequest request) {
        String txNo = transactionService.transfer(
                request.getTxNo(),
                request.getFromAccountNo(),
                request.getToAccountNo(),
                request.getAmount());
        return ApiResult.ok(txNo);
    }

    @Operation(summary = "人工审核交易", description = "对 PENDING_REVIEW 交易进行审核：通过则 Confirm，拒绝则 Cancel")
    @PostMapping("/{txNo}/review")
    public ApiResult<Void> review(@PathVariable @NotBlank String txNo, @RequestBody @Valid ReviewRequest request) {
        transactionService.reviewTransaction(txNo, request.isApproved(), request.getReviewer());
        return ApiResult.ok();
    }

    @Operation(summary = "查询交易状态", description = "T21：异步受理后凭 txNo 查询交易当前状态/终态（DB 为准）")
    @GetMapping("/{txNo}")
    public ApiResult<TransactionStatusResponse> status(@PathVariable @NotBlank String txNo) {
        return ApiResult.ok(transactionService.queryStatus(txNo));
    }

    @Operation(summary = "查询账户交易历史", description = "供 ai-service 风控工具查询某账户过去 N 小时交易记录；T21 起支持分页（hours 上限 720，size 上限 100）")
    @GetMapping("/history")
    public List<TransactionSummary> history(@RequestParam String accountNo,
                                            @RequestParam(defaultValue = "24") int hours,
                                            @RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        if (hours <= 0 || hours > 720) {
            throw new IllegalArgumentException("hours 必须在 (0, 720] 区间");
        }
        int safePage = Math.max(1, page);
        int safeSize = (size < 1 || size > 100) ? 20 : size;
        LocalDateTime since = LocalDateTime.now().minusHours(hours);
        return transactionLogMapper
                .selectHistoryByAccount(accountNo, since, (long) (safePage - 1) * safeSize, safeSize)
                .stream()
                .map(TransactionController::toSummary)
                .toList();
    }

    @Operation(summary = "查询账户账龄", description = "供 ai-service 风控工具查询账户开户至今天数；账户不存在或查询失败返回 0（与原降级行为一致）")
    @GetMapping("/account-age")
    public long accountAge(@RequestParam String accountNo) {
        try {
            AccountResponse account = accountClient.getAccount(accountNo);
            if (account == null || account.getCreateTime() == null) {
                return 0L;
            }
            return Math.max(0L, ChronoUnit.DAYS.between(account.getCreateTime(), LocalDateTime.now()));
        } catch (Exception e) {
            log.warn("查询账户账龄失败, accountNo={}, err={}", accountNo, e.getMessage());
            return 0L;
        }
    }

    private static TransactionSummary toSummary(TransactionLog log) {
        TransactionSummary s = new TransactionSummary();
        s.setTxNo(log.getTxNo());
        s.setAmount(log.getAmount());
        s.setCounterpartAccountNo(log.getCounterpartAccountNo());
        s.setTime(log.getCreateTime());
        return s;
    }
}
