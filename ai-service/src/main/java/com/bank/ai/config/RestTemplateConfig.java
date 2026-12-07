package com.bank.ai.config;

import com.bank.common.security.ApiKeyInterceptor;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * 出站 RestTemplate 配置（T26 拆分双 Bean）。
 * 原先 LLM 与内部工具调用共用单一 RestTemplate（读超时 3s）——对 LLM 生成过短，
 * 正常慢响应也被判超时走降级；对内部工具又缺少鉴权头。
 *
 * - llmRestTemplate:   LLM 专用，连接 3s / 读 30s，Apache HttpClient 连接池（每路由 20/总 50）。
 * - toolsRestTemplate: 内部工具专用，连接 2s / 读 3s，挂 API Key 透传拦截器（T23）。
 */
@Configuration
public class RestTemplateConfig {

    @Bean
    public RestTemplate llmRestTemplate() {
        PoolingHttpClientConnectionManager connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setMaxConnPerRoute(20)
                .setMaxConnTotal(50)
                .build();
        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectTimeout(Timeout.ofMilliseconds(Duration.ofSeconds(3).toMillis()))
                .setResponseTimeout(Timeout.ofMilliseconds(Duration.ofSeconds(30).toMillis()))
                .build();
        CloseableHttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .build();
        return new RestTemplate(new HttpComponentsClientHttpRequestFactory(httpClient));
    }

    @Bean
    public RestTemplate toolsRestTemplate(@Value("${security.api-key:}") String apiKey) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(2).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(3).toMillis());
        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.getInterceptors().add(new ApiKeyInterceptor(apiKey));
        return restTemplate;
    }
}
