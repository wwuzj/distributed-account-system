package com.bank.account.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bank.account.entity.AccountFreeze;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AccountFreezeMapper extends BaseMapper<AccountFreeze> {

    default AccountFreeze selectByTxAndAccount(String txNo, String accountNo) {
        return selectOne(new LambdaQueryWrapper<AccountFreeze>()
                .eq(AccountFreeze::getTxNo, txNo)
                .eq(AccountFreeze::getAccountNo, accountNo));
    }
}
