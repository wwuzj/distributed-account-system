package com.bank.account.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bank.account.entity.Account;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AccountMapper extends BaseMapper<Account> {

    default Account selectByAccountNo(String accountNo) {
        return selectOne(new LambdaQueryWrapper<Account>()
                .eq(Account::getAccountNo, accountNo));
    }

    default Account selectForUpdate(String accountNo) {
        return selectOne(new LambdaQueryWrapper<Account>()
                .eq(Account::getAccountNo, accountNo)
                .last("FOR UPDATE"));
    }

    @Delete("DELETE FROM account WHERE account_no = #{accountNo}")
    int deleteByAccountNo(@Param("accountNo") String accountNo);
}
