package com.bank.transaction.client;

import com.bank.common.dto.*;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;

@Component
public class AccountClient {

    private final RestTemplate restTemplate;
    private final String accountServiceUrl;

    public AccountClient(RestTemplate restTemplate,
                         @Value("${account.service.url}") String accountServiceUrl) {
        this.restTemplate = restTemplate;
        this.accountServiceUrl = accountServiceUrl;
    }

    /**
     * 查询账户信息（风控工具查询账龄使用）
     * 账户不存在时 account-service 返回异常，由调用方容错降级。
     */
    public AccountResponse getAccount(String accountNo) {
        return restTemplate.getForObject(accountServiceUrl + "/" + accountNo, AccountResponse.class);
    }

    /**
     * tryFreeze 非幂等（冻结金额），仅熔断不重试（T10）
     */
    @CircuitBreaker(name = "accountTry")
    public TryResult tryFreeze(String accountNo, String txNo, BigDecimal amount) {
        return tryFreeze(accountNo, txNo, amount, "DEBIT");
    }

    @CircuitBreaker(name = "accountTry")
    public TryResult tryFreeze(String accountNo, String txNo, BigDecimal amount, String type) {
        TryRequest req = new TryRequest();
        req.setTxNo(txNo);
        req.setAmount(amount);
        req.setType(type);
        return restTemplate.postForObject(
                accountServiceUrl + "/" + accountNo + "/try", req, TryResult.class);
    }

    /**
     * confirm/cancel 幂等，可重试 + 熔断（T10）。
     * 注：@Retry 未显式配置 retryExceptions 时默认对所有异常重试（含业务异常），
     * confirm/cancel 幂等所以重试无副作用；如需收紧可配置 retry-exceptions。
     */
    @Retry(name = "accountConfirm")
    @CircuitBreaker(name = "accountConfirm")
    public String confirm(String accountNo, String txNo) {
        ConfirmRequest req = new ConfirmRequest();
        req.setTxNo(txNo);
        return restTemplate.postForObject(
                accountServiceUrl + "/" + accountNo + "/confirm", req, String.class);
    }

    @Retry(name = "accountConfirm")
    @CircuitBreaker(name = "accountConfirm")
    public String cancel(String accountNo, String txNo) {
        CancelRequest req = new CancelRequest();
        req.setTxNo(txNo);
        return restTemplate.postForObject(
                accountServiceUrl + "/" + accountNo + "/cancel", req, String.class);
    }
}
