package com.bank.account.config;

import com.bank.common.utils.SnowflakeIdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 雪花 ID 配置（T33）。
 * account-service 开户原先使用静态 SnowflakeIdGenerator.nextIdStr()（workerId 固定为 1），
 * 多实例部署会生成重复账号；改为注入可配置实例，与 transaction-service（T14）保持一致。
 * worker-id 经环境变量注入（如 K8s StatefulSet ordinal / compose 下 WORKER_ID）。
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
