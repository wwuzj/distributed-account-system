package com.bank.ai.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI aiServiceOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("AI 服务 API")
                .description("分布式账户交易系统 - AI 服务接口文档，提供风控 Agent 与对账 Agent 能力")
                .version("v1.0.0"));
    }
}
