package com.bank.transaction.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * ShedLock 分布式定时锁配置（T5）。
 *
 * 问题：@Scheduled 每实例都会执行，多实例部署时会对同一笔交易重复 cancel/confirm。
 * 方案：用 ShedLock 在 transaction 库维护 shedlock 表，保证同一时刻只有一个实例持有锁执行补偿。
 *
 * 使用 DataSource 直接构造 JdbcTemplate（而非注入自动配置的 JdbcTemplate），
 * 因为本项目用 dynamic-datasource，默认 JdbcTemplate 自动配置未必生效；
 * 这里取主数据源(transaction 库)即可，shedlock 表即建在该库。
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "10m", defaultLockAtLeastFor = "1m")
public class ShedLockConfig {

    @Bean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(
                JdbcTemplateLockProvider.Configuration.builder()
                        .withJdbcTemplate(new JdbcTemplate(dataSource))
                        .usingDbTime()
                        .build());
    }
}
