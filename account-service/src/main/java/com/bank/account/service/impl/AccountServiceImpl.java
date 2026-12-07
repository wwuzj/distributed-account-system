package com.bank.account.service.impl;

import com.bank.account.entity.Account;
import com.bank.account.entity.AccountFreeze;
import com.bank.account.exception.AccountNotFoundException;
import com.bank.account.mapper.AccountFreezeMapper;
import com.bank.account.mapper.AccountMapper;
import com.bank.account.service.AccountService;
import com.bank.common.dto.TryResult;
import com.bank.common.utils.SnowflakeIdGenerator;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
public class AccountServiceImpl implements AccountService {

    private final AccountMapper accountMapper;
    private final AccountFreezeMapper freezeMapper;
    private final SnowflakeIdGenerator snowflake;

    public AccountServiceImpl(AccountMapper accountMapper,
                              AccountFreezeMapper freezeMapper,
                              SnowflakeIdGenerator snowflake) {
        this.accountMapper = accountMapper;
        this.freezeMapper = freezeMapper;
        this.snowflake = snowflake;
    }

    @Override
    public Account openAccount(String userName) {
        Account account = new Account();
        // T33: 改用注入的可配置实例（原静态调用 workerId 固定 1，多实例会生成重复账号）
        account.setAccountNo(snowflake.generateIdStr());
        account.setUserName(userName);
        account.setBalance(BigDecimal.ZERO);
        account.setFrozenAmount(BigDecimal.ZERO);
        account.setStatus("ACTIVE");
        accountMapper.insert(account);
        return account;
    }

    @Override
    public Account getAccount(String accountNo) {
        return accountMapper.selectByAccountNo(accountNo);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TryResult tryFreeze(String accountNo, String txNo, BigDecimal amount, String type) {
        // T16: 服务端二次校验——不依赖入口层 @Valid，防止 MQ/内部路径绕过校验破坏资金状态
        if (txNo == null || txNo.isBlank()) {
            return TryResult.fail("事务编号不能为空");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return TryResult.fail("金额必须大于 0");
        }
        if (!"DEBIT".equals(type) && !"CREDIT".equals(type)) {
            return TryResult.fail("冻结类型非法: " + type);
        }

        // T16: 先锁账户行，再在锁内做幂等检查——消除原"锁外查询→锁内插入"的 TOCTOU 竞态。
        // 原顺序下两个并发 Try 都查不到冻结记录，第二个在行锁上等待、第一个提交后继续执行，
        // 导致同一笔交易冻结两次。锁内检查后，后到者在持锁状态下必然看到已提交的冻结记录。
        Account account = accountMapper.selectForUpdate(accountNo);
        if (account == null) {
            return TryResult.fail("账户不存在: " + accountNo);
        }

        AccountFreeze existing = freezeMapper.selectByTxAndAccount(txNo, accountNo);
        if (existing != null) {
            if ("REDO".equals(existing.getStatus())) {
                return TryResult.fail("交易已被取消（空悬挂）");
            }
            return TryResult.alreadyProcessed(existing.getStatus());
        }

        // T16: 账户状态校验——FROZEN/CLOSED 账户不允许发生资金变动
        if (!"ACTIVE".equals(account.getStatus())) {
            return TryResult.fail("账户状态不可用: " + account.getStatus());
        }

        // 根据交易类型确定冻结金额：如果是扣款(DEBIT)类型则冻结指定金额，
        // 否则冻结金额为0（如收款CREDIT类型不需要冻结资金）
        BigDecimal freezeAmount = "DEBIT".equals(type) ? amount : BigDecimal.ZERO;
        BigDecimal available = account.getBalance().subtract(account.getFrozenAmount());
        if (available.compareTo(freezeAmount) < 0) {
            return TryResult.fail("可用余额不足");
        }

        account.setFrozenAmount(account.getFrozenAmount().add(freezeAmount));
        accountMapper.updateById(account);

        AccountFreeze freeze = new AccountFreeze();
        freeze.setTxNo(txNo);
        freeze.setAccountNo(accountNo);
        freeze.setAmount(amount);
        freeze.setType(type);
        freeze.setStatus("FROZEN");
        try {
            freezeMapper.insert(freeze);
        } catch (DuplicateKeyException e) {
            // T16: uk_tx_account 唯一索引兜底。与该记录冲突说明另一并发路径已完成冻结且已提交
            // (同一 (tx_no,account_no) 必然同行锁,本方法已等其释放,故此处可见)。
            // 必须先回滚本次内存中的冻结金额增量再以幂等结果返回:
            // 返回 fail 会让上层触发 cancel,把"赢家"的冻结误释放。
            account.setFrozenAmount(account.getFrozenAmount().subtract(freezeAmount));
            accountMapper.updateById(account);
            AccountFreeze winner = freezeMapper.selectByTxAndAccount(txNo, accountNo);
            if (winner != null && !"REDO".equals(winner.getStatus())) {
                return TryResult.alreadyProcessed(winner.getStatus());
            }
            return TryResult.fail("交易已被取消（空悬挂）");
        }

        return TryResult.success();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirm(String accountNo, String txNo) {
        AccountFreeze freeze = freezeMapper.selectByTxAndAccount(txNo, accountNo);
        if (freeze == null) {
            throw new IllegalStateException("未找到Try记录，可能是空悬挂");
        }
        if ("CONFIRMED".equals(freeze.getStatus())) {
            return;
        }
        if ("CANCELLED".equals(freeze.getStatus())) {
            throw new IllegalStateException("已取消的交易不能确认");
        }

        Account account = accountMapper.selectForUpdate(accountNo);
        if (account == null) {
            throw new AccountNotFoundException("账户不存在: " + accountNo);
        }

        if ("DEBIT".equals(freeze.getType())) {
            account.setFrozenAmount(account.getFrozenAmount().subtract(freeze.getAmount()));
            account.setBalance(account.getBalance().subtract(freeze.getAmount()));
        } else {
            account.setBalance(account.getBalance().add(freeze.getAmount()));
        }
        accountMapper.updateById(account);

        freeze.setStatus("CONFIRMED");
        freezeMapper.updateById(freeze);

    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(String accountNo, String txNo) {
        AccountFreeze freeze = freezeMapper.selectByTxAndAccount(txNo, accountNo);
        if (freeze == null) {
            AccountFreeze redo = new AccountFreeze();
            redo.setTxNo(txNo);
            redo.setAccountNo(accountNo);
            redo.setAmount(BigDecimal.ZERO);
            redo.setType("REDO");
            redo.setStatus("REDO");
            freezeMapper.insert(redo);
            return;
        }
        if ("CANCELLED".equals(freeze.getStatus()) || "REDO".equals(freeze.getStatus())) {
            return;
        }
        if ("CONFIRMED".equals(freeze.getStatus())) {
            throw new IllegalStateException("已确认不能取消");
        }

        Account account = accountMapper.selectForUpdate(accountNo);
        if (account == null) {
            throw new AccountNotFoundException("账户不存在: " + accountNo);
        }

        if ("DEBIT".equals(freeze.getType())) {
            account.setFrozenAmount(account.getFrozenAmount().subtract(freeze.getAmount()));
            accountMapper.updateById(account);
        }

        freeze.setStatus("CANCELLED");
        freezeMapper.updateById(freeze);
    }
}
