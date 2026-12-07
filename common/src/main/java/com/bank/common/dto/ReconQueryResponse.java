package com.bank.common.dto;

/**
 * 对账 Agent 回答响应（ai-service -> 调用方）
 */
public class ReconQueryResponse {

    private String answer;

    public ReconQueryResponse() {
    }

    public ReconQueryResponse(String answer) {
        this.answer = answer;
    }

    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
}
