package com.bank.account;

import com.bank.account.entity.Account;
import com.bank.account.entity.AccountFreeze;
import com.bank.account.mapper.AccountFreezeMapper;
import com.bank.account.mapper.AccountMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class AccountMapperTest {

    @Autowired
    private AccountMapper accountMapper;

    @Autowired
    private AccountFreezeMapper accountFreezeMapper;

    @Test
    void testInsertAndQueryAccount() {
        // 1. 插入账户
        Account account = new Account();
        account.setAccountNo("ACC_TEST_001");
        account.setUserName("张三");
        account.setBalance(BigDecimal.ZERO);
        account.setFrozenAmount(BigDecimal.ZERO);
        account.setStatus("ACTIVE");
        account.setVersion(0);

        int rows = accountMapper.insert(account);
        assertEquals(1, rows);
        assertNotNull(account.getId());

        // 2. 查询账户
        Account queried = accountMapper.selectById(account.getId());
        assertNotNull(queried);
        assertEquals("ACC_TEST_001", queried.getAccountNo());
        assertEquals("张三", queried.getUserName());
        assertEquals(0, BigDecimal.ZERO.compareTo(queried.getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(queried.getFrozenAmount()));
        // 数据库中定义balance DECIMAL(18,2) NOT NULL DEFAULT 0.00，
        // MySQL 的 DECIMAL(18,2) 列固定 scale=2，读回来时 MyBatis 构造的是 new BigDecimal("0.00") ，scale 为 2。
        // BigDecimal.equals() 比较的不只是数值，还有 精度（scale），compareTo 只比较 数值 ，忽略 scale。
        // 面试加分项 ：这就是为什么金融代码中 BigDecimal 永远用 compareTo 而非 equals —— equals 比较 scale 会导致 0 != 0.00 的诡异 bug。
        assertEquals("ACTIVE", queried.getStatus());

        // 3. 清理测试数据
        accountMapper.deleteById(account.getId());
    }

    @Test
    void testInsertAndQueryFreeze() {
        // 1. 插入冻结记录
        AccountFreeze freeze = new AccountFreeze();
        freeze.setTxNo("TX_TEST_001");
        freeze.setAccountNo("ACC_TEST_001");
        freeze.setAmount(new BigDecimal("100.00"));
        freeze.setType("DEBIT");
        freeze.setStatus("FROZEN");

        int rows = accountFreezeMapper.insert(freeze);
        assertEquals(1, rows);
        assertNotNull(freeze.getId());

        // 2. 查询冻结记录
        AccountFreeze queried = accountFreezeMapper.selectById(freeze.getId());
        assertNotNull(queried);
        assertEquals("TX_TEST_001", queried.getTxNo());
        assertEquals("ACC_TEST_001", queried.getAccountNo());
        assertEquals(0, new BigDecimal("100.00").compareTo(queried.getAmount()));
        assertEquals("DEBIT", queried.getType());
        assertEquals("FROZEN", queried.getStatus());

        // 3. 清理测试数据
        accountFreezeMapper.deleteById(freeze.getId());
    }
}
