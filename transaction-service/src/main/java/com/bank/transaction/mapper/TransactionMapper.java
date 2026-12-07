package com.bank.transaction.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bank.transaction.entity.Transaction;
import com.baomidou.dynamic.datasource.annotation.DS;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
@DS("transaction")
public interface TransactionMapper extends BaseMapper<Transaction> {

    /**
     * 查询长时间处于指定中间状态的交易（需要补偿）。
     * T28: 加 LIMIT 限量——原先无分页，积压时一次性全量载入内存，处理不完下轮重复扫描。
     */
    default List<Transaction> selectStuckTransactions(String status, LocalDateTime threshold, int limit) {
        return selectList(new LambdaQueryWrapper<Transaction>()
                .eq(Transaction::getStatus, status)
                .le(Transaction::getUpdateTime, threshold)
                .orderByAsc(Transaction::getId)
                .last("LIMIT " + limit));
    }

    /**
     * 查询 PENDING_REVIEW 且 riskResult 为空（LLM 尚未回写）的超时交易，
     * 用于异步风控超时自动取消（5min 兜底）。
     * T27: 超时锚点改用 risk_sent_time（发送时间），无该值时回退 update_time——
     * 原先任何无关状态更新都会重置 5min 超时窗口。
     */
    default List<Transaction> selectAsyncRiskTimeout(LocalDateTime threshold) {
        return selectList(new LambdaQueryWrapper<Transaction>()
                .eq(Transaction::getStatus, "PENDING_REVIEW")
                .isNull(Transaction::getRiskResult)
                .apply("COALESCE(risk_sent_time, update_time) <= {0}", threshold));
    }

    /**
     * 查询 PENDING_REVIEW 且 riskResult 非空（LLM 已回写 MANUAL_REVIEW，等人工）的超时交易，
     * 用于人工审核超时自动取消（24h 兜底）。
     */
    default List<Transaction> selectManualReviewTimeout(LocalDateTime threshold) {
        return selectList(new LambdaQueryWrapper<Transaction>()
                .eq(Transaction::getStatus, "PENDING_REVIEW")
                .isNotNull(Transaction::getRiskResult)
                .le(Transaction::getUpdateTime, threshold));
    }
}
