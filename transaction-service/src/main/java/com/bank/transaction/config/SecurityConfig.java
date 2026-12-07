package com.bank.transaction.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 安全配置（T12）。
 * 当前放行所有请求（框架就绪，不阻断现有调用/测试）。
 * 后续接入鉴权策略（如 OAuth2 资源服务器、API Key、服务间 mTLS）时，
 * 在此处收缩 authorizeHttpRequests 规则即可，例如：
 *   .requestMatchers("/api/transactions/transfer").authenticated()
 *   .requestMatchers("/actuator/**").hasRole("MONITOR")
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
