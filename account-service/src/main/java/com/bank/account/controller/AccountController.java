package com.bank.account.controller;

import com.bank.account.entity.Account;
import com.bank.account.exception.AccountNotFoundException;
import com.bank.account.service.AccountService;
import com.bank.common.dto.AccountResponse;
import com.bank.common.dto.CancelRequest;
import com.bank.common.dto.ConfirmRequest;
import com.bank.common.dto.OpenAccountRequest;
import com.bank.common.dto.TryRequest;
import com.bank.common.dto.TryResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@Tag(name = "账户管理", description = "账户开户、查询以及 TCC 资金操作接口")
@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "开户", description = "根据用户名创建新账户，自动生成账号")
    @PostMapping
    public AccountResponse openAccount(@RequestBody @Valid OpenAccountRequest request) {
        Account account = accountService.openAccount(request.getUserName());
        return toResponse(account);
    }

    @Operation(summary = "查询账户", description = "根据账号查询账户余额、冻结金额等信息")
    @GetMapping("/{accountNo}")
    public AccountResponse getAccount(@PathVariable("accountNo") String accountNo) {
        Account account = accountService.getAccount(accountNo);
        // T16: 判空返回 404，而非让 toResponse 抛 NPE 变成 500
        if (account == null) {
            throw new AccountNotFoundException("账户不存在: " + accountNo);
        }
        return toResponse(account);
    }

    @Operation(summary = "TCC Try", description = "冻结账户金额，幂等。type=DEBIT 出金账户冻结，CREDIT 入金账户仅记录")
    @PostMapping("/{accountNo}/try")
    public TryResult tryFreeze(@PathVariable("accountNo") String accountNo,
                               @RequestBody @Valid TryRequest request) {
        return accountService.tryFreeze(accountNo, request.getTxNo(), request.getAmount(), request.getType());
    }

    @Operation(summary = "TCC Confirm", description = "确认冻结金额，扣减出金账户余额、增加入金账户余额，幂等")
    @PostMapping("/{accountNo}/confirm")
    public String confirm(@PathVariable("accountNo") String accountNo,
                          @RequestBody @Valid ConfirmRequest request) {
        accountService.confirm(accountNo, request.getTxNo());
        return "Confirm成功";
    }

    @Operation(summary = "TCC Cancel", description = "释放冻结金额，幂等；支持空悬挂处理")
    @PostMapping("/{accountNo}/cancel")
    public String cancel(@PathVariable("accountNo") String accountNo,
                         @RequestBody @Valid CancelRequest request) {
        accountService.cancel(accountNo, request.getTxNo());
        return "Cancel成功";
    }

    private AccountResponse toResponse(Account account) {
        AccountResponse resp = new AccountResponse();
        resp.setAccountNo(account.getAccountNo());
        resp.setUserName(account.getUserName());
        resp.setBalance(account.getBalance());
        resp.setFrozenAmount(account.getFrozenAmount());
        resp.setStatus(account.getStatus());
        resp.setCreateTime(account.getCreateTime());
        return resp;
    }
}
