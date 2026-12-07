package com.bank.transaction.rule;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机内存滑动窗口频次统计（T25 降级实现，无 Redis 环境使用）。
 * 方法级 synchronized 保证线程安全；窗口外数据随下次访问清理。
 * 注意：多实例部署时各实例独立计数，高频检测会失效，生产应使用 Redis 实现。
 */
public class InMemoryFrequencyCounter implements FrequencyCounter {

    private final Map<String, Deque<LocalDateTime>> windowByAccount = new ConcurrentHashMap<>();
    private final int windowMinutes;

    public InMemoryFrequencyCounter(int windowMinutes) {
        this.windowMinutes = windowMinutes;
    }

    @Override
    public synchronized int recordAndCount(String accountNo, LocalDateTime now) {
        if (accountNo == null) {
            return 0;
        }
        Deque<LocalDateTime> times = windowByAccount.computeIfAbsent(accountNo, k -> new ArrayDeque<>());
        times.addLast(now);
        LocalDateTime windowStart = now.minusMinutes(windowMinutes);
        while (!times.isEmpty() && times.peekFirst().isBefore(windowStart)) {
            times.pollFirst();
        }
        if (times.isEmpty()) {
            windowByAccount.remove(accountNo, times);
        }
        return times.size();
    }

    @Override
    public synchronized void reset() {
        windowByAccount.clear();
    }
}
