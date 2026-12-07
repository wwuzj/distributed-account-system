package com.bank.transaction.config;

import com.bank.common.utils.SnowflakeIdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 雪花ID生成器配置（T14）。
 * 通过配置项注入独立 workerId/datacenterId，避免多实例部署时生成重复 ID。
 * 多实例部署时，各实例需使用不同的 snowflake.worker-id（如 1/2/3...）。
 */
@Configuration
public class SnowflakeConfig {

    @Bean
    public SnowflakeIdGenerator snowflakeIdGenerator(
            @Value("${snowflake.worker-id:1}") long workerId,
            @Value("${snowflake.datacenter-id:1}") long datacenterId) {
        return new SnowflakeIdGenerator(workerId, datacenterId);
    }
}
