package com.bank.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * DeepSeek 模型配置（T26 补齐生成参数）。
 */
@Configuration
@ConfigurationProperties(prefix = "deepseek")
public class DeepSeekProperties {

    /** DeepSeek API Key（通过环境变量 DEEPSEEK_API_KEY 注入） */
    private String apiKey;

    /** API Base URL */
    private String baseUrl = "https://api.deepseek.com";

    /** 使用的模型名称 */
    private String model = "deepseek-chat";

    /** 采样温度（T26 起可配，原写死 0.2） */
    private double temperature = 0.2;

    /** 单次生成最大 token 数（成本可控，原未设置） */
    private Integer maxTokens = 512;

    /** 响应格式：json_object 强制结构化输出（DeepSeek 兼容 OpenAI response_format） */
    private String responseFormat = "json_object";

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    public double getTemperature() { return temperature; }
    public void setTemperature(double temperature) { this.temperature = temperature; }

    public Integer getMaxTokens() { return maxTokens; }
    public void setMaxTokens(Integer maxTokens) { this.maxTokens = maxTokens; }

    public String getResponseFormat() { return responseFormat; }
    public void setResponseFormat(String responseFormat) { this.responseFormat = responseFormat; }
}
