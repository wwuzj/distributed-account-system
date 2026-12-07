package com.bank.transaction.rule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 Redis ZSet 的滑动窗口频次统计（T25 默认实现）。
 *
 * 三步：ZREMRANGEBYSCORE 清窗口外旧数据 → ZADD 记录本次 → ZCARD 计数。
 * key 设 TTL=窗口+1 分钟，不活跃账户自动淘汰，内存有界；
 * 计数跨实例共享，多实例部署下高频检测不再失效。
 * 三步非严格原子（无 pipeline/Lua），统计值瞬时误差 ±1 笔，对"窗口内 ≥10 笔"这类阈值判断可接受。
 */
public class RedisFrequencyCounter implements FrequencyCounter {

    private static final Logger log = LoggerFactory.getLogger(RedisFrequencyCounter.class);

    private final StringRedisTemplate redisTemplate;
    private final int windowMinutes;
    private final AtomicLong memberSeq = new AtomicLong();

    public RedisFrequencyCounter(StringRedisTemplate redisTemplate, int windowMinutes) {
        this.redisTemplate = redisTemplate;
        this.windowMinutes = windowMinutes;
    }

    @Override
    public int recordAndCount(String accountNo, LocalDateTime now) {
        if (accountNo == null) {
            return 0;
        }
        try {
            String key = "rule:freq:" + accountNo;
            long nowMillis = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            long windowStart = nowMillis - windowMinutes * 60_000L;
            // member 需唯一，否则同毫秒多次交易只记一条
            String member = nowMillis + ":" + memberSeq.incrementAndGet()
                    + ":" + ThreadLocalRandom.current().nextInt(1000);
            redisTemplate.opsForZSet().removeRangeByScore(key, 0, windowStart);
            redisTemplate.opsForZSet().add(key, member, nowMillis);
            Long count = redisTemplate.opsForZSet().zCard(key);
            redisTemplate.expire(key, Duration.ofMinutes(windowMinutes + 1));
            return count == null ? 1 : count.intValue();
        } catch (Exception e) {
            // Redis 不可用时按 1 笔计（不误判高频），并由上层指标/日志暴露
            log.warn("高频统计 Redis 异常，本轮按 1 笔计, accountNo={}, err={}", accountNo, e.getMessage());
            return 1;
        }
    }
}
