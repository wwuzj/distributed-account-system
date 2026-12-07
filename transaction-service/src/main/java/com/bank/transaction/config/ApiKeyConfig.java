package com.bank.transaction.config;

import com.bank.common.security.ApiKeyFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * API Key 鉴权注册（T23）。
 * 保护 /api/* 全部业务接口——重点是 POST /transfer 与 POST /{txNo}/review
 * （后者原先 permitAll，等于资金放行后门）。actuator / swagger 不在 /api 前缀下，不受影响。
 * security.api-key 未配置时过滤器直通（本地零依赖演示模式），启动输出告警。
 */
@Configuration
public class ApiKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyConfig.class);

    @Bean
    public FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(
            @Value("${security.api-key:}") String apiKey) {
        FilterRegistrationBean<ApiKeyFilter> reg =
                new FilterRegistrationBean<>(new ApiKeyFilter(apiKey));
        reg.addUrlPatterns("/api/*");
        reg.setOrder(1);
        if (apiKey.isBlank()) {
            log.warn("security.api-key 未配置，/api/* 接口鉴权未启用（仅限本地演示环境）");
        } else {
            log.info("API Key 鉴权已启用，保护路径 /api/*");
        }
        return reg;
    }
}
