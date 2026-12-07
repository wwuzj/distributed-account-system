package com.bank.ai.llm;

/**
 * LLM 客户端抽象
 * 通过该接口隔离具体大模型实现，便于在未配置 API Key 时降级。
 */
public interface LlmClient {

    /**
     * 是否可用（如已配置 API Key）
     */
    boolean isAvailable();

    /**
     * 发起一次对话补全
     *
     * @param systemPrompt 系统提示词
     * @param userPrompt   用户输入
     * @return 模型返回的文本内容
     */
    String chat(String systemPrompt, String userPrompt);
}
