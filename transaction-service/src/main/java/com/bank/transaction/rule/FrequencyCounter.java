package com.bank.transaction.rule;

import java.time.LocalDateTime;

/**
 * 高频规则频次统计抽象（T25）。
 * 原实现是 JVM 内 ConcurrentHashMap&lt;ArrayDeque&gt;：非线程安全、内存无界、多实例各自计数。
 * 抽象出接口后默认用 Redis ZSet 滑动窗口实现（多实例一致），无 Redis 环境可切内存实现。
 */
public interface FrequencyCounter {

    /**
     * 记录一次交易并返回滑动窗口内（含本次）的交易笔数。
     * 实现必须线程安全。
     */
    int recordAndCount(String accountNo, LocalDateTime now);

    /** 清空统计（测试用），Redis 实现为 no-op */
    default void reset() {
    }
}
