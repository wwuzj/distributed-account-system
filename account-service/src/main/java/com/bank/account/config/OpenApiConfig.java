package com.bank.account.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI accountServiceOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("账户服务 API")
                .description("分布式账户交易系统 - 账户服务接口文档，提供账户管理与 TCC 资金冻结/确认/取消能力")
                .version("v1.0.0")
                .contact(new Contact().name("Bank Team"))
                .license(new License().name("MIT")));
    }
}
