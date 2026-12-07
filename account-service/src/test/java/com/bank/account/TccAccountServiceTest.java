package com.bank.account;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bank.account.entity.Account;
import com.bank.account.entity.AccountFreeze;
import com.bank.account.mapper.AccountFreezeMapper;
import com.bank.account.mapper.AccountMapper;
import com.bank.account.service.AccountService;
import com.bank.common.dto.TryResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class TccAccountServiceTest {

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountMapper accountMapper;

    @Autowired
    private AccountFreezeMapper freezeMapper;

    private final String accountNo = "ACC_TCC_TEST_001";

    @AfterEach
    void cleanup() {
        deleteFreezes();
        accountMapper.deleteByAccountNo(accountNo);
    }

    @Test
    void tryConfirmShouldDeductBalanceAndBeIdempotent() {
        createAccount(new BigDecimal("100.00"));
        String txNo = "TX_TCC_CONFIRM_001";

        TryResult tryResult = accountService.tryFreeze(accountNo, txNo, new BigDecimal("30.00"), "DEBIT");
        assertTrue(tryResult.isSuccess());

        Account afterTry = accountMapper.selectByAccountNo(accountNo);
        assertEquals(0, new BigDecimal("100.00").compareTo(afterTry.getBalance()));
        assertEquals(0, new BigDecimal("30.00").compareTo(afterTry.getFrozenAmount()));

        accountService.confirm(accountNo, txNo);
        accountService.confirm(accountNo, txNo);

        Account afterConfirm = accountMapper.selectByAccountNo(accountNo);
        assertEquals(0, new BigDecimal("70.00").compareTo(afterConfirm.getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(afterConfirm.getFrozenAmount()));
        assertEquals("CONFIRMED", freezeMapper.selectByTxAndAccount(txNo, accountNo).getStatus());
    }

    @Test
    void tryFailureShouldNotFreezeBalance() {
        createAccount(new BigDecimal("20.00"));

        TryResult result = accountService.tryFreeze(accountNo, "TX_TCC_TRY_FAIL_001", new BigDecimal("30.00"), "DEBIT");

        assertFalse(result.isSuccess());
        Account account = accountMapper.selectByAccountNo(accountNo);
        assertEquals(0, new BigDecimal("20.00").compareTo(account.getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(account.getFrozenAmount()));
    }

    @Test
    void tryCancelShouldRestoreFrozenAmountAndBeIdempotent() {
        createAccount(new BigDecimal("100.00"));
        String txNo = "TX_TCC_CANCEL_001";

        TryResult tryResult = accountService.tryFreeze(accountNo, txNo, new BigDecimal("40.00"), "DEBIT");
        assertTrue(tryResult.isSuccess());

        accountService.cancel(accountNo, txNo);
        accountService.cancel(accountNo, txNo);

        Account account = accountMapper.selectByAccountNo(accountNo);
        AccountFreeze freeze = freezeMapper.selectByTxAndAccount(txNo, accountNo);
        assertEquals(0, new BigDecimal("100.00").compareTo(account.getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(account.getFrozenAmount()));
        assertEquals("CANCELLED", freeze.getStatus());
    }

    @Test
    void emptyCancelShouldRejectLaterTry() {
        createAccount(new BigDecimal("100.00"));
        String txNo = "TX_TCC_EMPTY_CANCEL_001";

        accountService.cancel(accountNo, txNo);
        TryResult tryResult = accountService.tryFreeze(accountNo, txNo, new BigDecimal("10.00"), "DEBIT");

        Account account = accountMapper.selectByAccountNo(accountNo);
        AccountFreeze freeze = freezeMapper.selectByTxAndAccount(txNo, accountNo);
        assertFalse(tryResult.isSuccess());
        assertEquals("REDO", freeze.getStatus());
        assertEquals(0, new BigDecimal("100.00").compareTo(account.getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(account.getFrozenAmount()));
    }

    private void createAccount(BigDecimal balance) {
        deleteFreezes();
        accountMapper.deleteByAccountNo(accountNo);
        Account account = new Account();
        account.setAccountNo(accountNo);
        account.setUserName("TCC测试账户");
        account.setBalance(balance);
        account.setFrozenAmount(BigDecimal.ZERO);
        account.setStatus("ACTIVE");
        account.setVersion(0);
        accountMapper.insert(account);
    }

    private void deleteFreezes() {
        freezeMapper.delete(new LambdaQueryWrapper<AccountFreeze>()
                .eq(AccountFreeze::getAccountNo, accountNo));
    }
}
