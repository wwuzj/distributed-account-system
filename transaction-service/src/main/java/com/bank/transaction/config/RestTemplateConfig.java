package com.bank.transaction.config;

import com.bank.common.security.ApiKeyInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Configuration
public class RestTemplateConfig {

    /**
     * 统一给 transaction-service 的 RestTemplate 设置连接/读超时。
     * 该 Bean 被 AccountClient 与 RiskClient 共同注入：
     *  1) 防止账户服务无响应时转账线程永久阻塞（默认无超时 = 无限等待）；
     *  2) 让熔断器能正常捕获超时异常来触发熔断（否则熔断形同虚设）。
     * 取值对齐 ai-service（连接 2s / 读 3s），账户操作为单条 DB 事务，ms 级完成，过长只会放大阻塞窗口。
     * T23: 挂载 API Key 拦截器，服务间调用（account-service / ai-service）自动透传密钥；
     * 密钥为空时不加头（与对端演示模式配对）。
     */
    @Bean
    public RestTemplate restTemplate(@Value("${security.api-key:}") String apiKey) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(2).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(3).toMillis());
        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.getInterceptors().add(new ApiKeyInterceptor(apiKey));
        return restTemplate;
    }
}
