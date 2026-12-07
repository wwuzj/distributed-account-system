package com.bank.account.service;

import com.bank.account.entity.Account;
import com.bank.common.dto.TryResult;

import java.math.BigDecimal;

public interface AccountService {

    Account openAccount(String userName);

    Account getAccount(String accountNo);

    TryResult tryFreeze(String accountNo, String txNo, BigDecimal amount, String type);

    void confirm(String accountNo, String txNo);

    void cancel(String accountNo, String txNo);
}
