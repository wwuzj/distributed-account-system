package com.bank.transaction.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bank.transaction.entity.TransactionLog;
import com.baomidou.dynamic.datasource.annotation.DS;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
@DS("transaction")
public interface TransactionLogMapper extends BaseMapper<TransactionLog> {

    /**
     * 查询指定日期的所有交易流水。
     * T28: 上界由 between(含端点)改为 lt——恰好落在次日 00:00:00.000 的记录
     * 原先会被前后两天各统计一次，对账口径出错。
     */
    default List<TransactionLog> selectLogsByDate(LocalDate date) {
        return selectList(new LambdaQueryWrapper<TransactionLog>()
                .ge(TransactionLog::getCreateTime, date.atStartOfDay())
                .lt(TransactionLog::getCreateTime, date.plusDays(1).atStartOfDay()));
    }

    /**
     * 查询某账户从 since 时刻起的交易流水（风控工具查历史用），按时间倒序。
     * T21 起支持分页（offset/limit 由 Controller 收敛为安全整数后传入）。
     */
    default List<TransactionLog> selectHistoryByAccount(String accountNo, LocalDateTime since,
                                                        long offset, int limit) {
        return selectList(new LambdaQueryWrapper<TransactionLog>()
                .eq(TransactionLog::getAccountNo, accountNo)
                .ge(TransactionLog::getCreateTime, since)
                .orderByDesc(TransactionLog::getCreateTime)
                .last("LIMIT " + offset + ", " + limit));
    }
}
