package com.bank.common.security;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * 服务间调用的 API Key 透传拦截器（T23）。
 * 挂在 RestTemplate 上，出站请求自动携带 X-API-Key，与对端 ApiKeyFilter 配对。
 * 密钥为空时不加头（对端同样未启用鉴权的演示模式）。
 */
public class ApiKeyInterceptor implements ClientHttpRequestInterceptor {

    private final String apiKey;

    public ApiKeyInterceptor(String apiKey) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        if (!apiKey.isEmpty()) {
            request.getHeaders().set(ApiKeyFilter.HEADER_NAME, apiKey);
        }
        return execution.execute(request, body);
    }
}
