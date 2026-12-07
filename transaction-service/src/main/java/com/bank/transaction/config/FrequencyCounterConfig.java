package com.bank.transaction.config;

import com.bank.transaction.rule.FrequencyCounter;
import com.bank.transaction.rule.InMemoryFrequencyCounter;
import com.bank.transaction.rule.RedisFrequencyCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 高频统计实现选择（T25）。
 * risk.rules.frequency-counter: redis（默认，多实例一致）| memory（无 Redis 演示环境）。
 */
@Configuration
public class FrequencyCounterConfig {

    private static final Logger log = LoggerFactory.getLogger(FrequencyCounterConfig.class);

    @Bean
    public FrequencyCounter frequencyCounter(
            StringRedisTemplate redisTemplate,
            @Value("${risk.rules.frequency-counter:redis}") String mode,
            @Value("${risk.rules.high-freq-window-minutes:60}") int windowMinutes) {
        if ("memory".equalsIgnoreCase(mode)) {
            log.warn("高频统计使用单机内存实现，多实例部署会失效（仅建议本地无 Redis 环境使用）");
            return new InMemoryFrequencyCounter(windowMinutes);
        }
        log.info("高频统计使用 Redis ZSet 滑动窗口实现, windowMinutes={}", windowMinutes);
        return new RedisFrequencyCounter(redisTemplate, windowMinutes);
    }
}
