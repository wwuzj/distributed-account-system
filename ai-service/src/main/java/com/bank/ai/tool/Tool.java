package com.bank.ai.tool;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记一个方法为可被 LLM 调用的工具（Function Calling）
 * 与 Spring AI 的 @Tool 语义一致，这里自定义以兼容当前 Spring Boot 3.2.5
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Tool {

    /**
     * 工具描述，LLM 依据该描述决定是否调用
     */
    String description();
}
