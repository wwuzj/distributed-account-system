package com.bank.common.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 对账 Agent 自然语言提问请求（调用方 -> ai-service；T26 补入参校验）
 */
public class ReconQueryRequest {

    /**
     * 用户的自然语言提问，如"今天对账有什么问题？"
     */
    @NotBlank(message = "提问内容不能为空")
    @Size(max = 500, message = "提问长度不能超过 500 字符")
    private String question;

    /**
     * 对账日期，格式 yyyy-MM-dd，可为空表示当日
     */
    @Pattern(regexp = "^$|[0-9]{4}-[0-9]{2}-[0-9]{2}", message = "日期格式必须为 yyyy-MM-dd")
    private String date;

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }

    public String getDate() { return date; }
    public void setDate(String date) { this.date = date; }
}
