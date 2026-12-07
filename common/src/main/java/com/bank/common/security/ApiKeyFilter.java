package com.bank.common.security;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * API Key 鉴权过滤器（T23）。
 * 纯 Servlet Filter 实现（不依赖 Spring Security），由各服务以 FilterRegistrationBean
 * 注册到 /api/* 路径；actuator / swagger 等路径不在此前缀下，天然放行。
 *
 * 配置 security.api-key 为空时过滤器直通（保留本地零依赖演示模式），启动时会输出告警。
 * 生产演进：网关统一鉴权（OAuth2/JWT）+ 服务间 mTLS，见《优化任务书v2.0.md》附录。
 */
public class ApiKeyFilter implements Filter {

    public static final String HEADER_NAME = "X-API-Key";

    private final String apiKey;

    public ApiKeyFilter(String apiKey) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    /** 未配置密钥 = 未启用鉴权（演示模式） */
    public boolean isEnabled() {
        return !apiKey.isEmpty();
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!isEnabled()) {
            chain.doFilter(request, response);
            return;
        }
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        String provided = req.getHeader(HEADER_NAME);
        if (apiKey.equals(provided)) {
            chain.doFilter(request, response);
            return;
        }
        resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getOutputStream().write(
                ("{\"code\":401,\"message\":\"Missing or invalid API key\",\"data\":null,\"txNo\":null}")
                        .getBytes(StandardCharsets.UTF_8));
    }
}
