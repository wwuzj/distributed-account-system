package com.bank.common.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 风控评估结果回写（MQ 消息，ai-service -> transaction-service）
 * ai-service 完成 LLM 评估后，异步发送此结果，transaction-service 消费后推进交易状态。
 */
public class RiskResultCommand {

    private String txNo;
    private String decision;
    private String reason;
    private double confidence;
    private int riskScore;
    private List<String> flags = new ArrayList<>();

    public RiskResultCommand() {
    }

    public RiskResultCommand(String txNo, String decision, String reason,
                             double confidence, int riskScore, List<String> flags) {
        this.txNo = txNo;
        this.decision = decision;
        this.reason = reason;
        this.confidence = confidence;
        this.riskScore = riskScore;
        this.flags = flags == null ? new ArrayList<>() : flags;
    }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getDecision() { return decision; }
    public void setDecision(String decision) { this.decision = decision; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }

    public int getRiskScore() { return riskScore; }
    public void setRiskScore(int riskScore) { this.riskScore = riskScore; }

    public List<String> getFlags() { return flags; }
    public void setFlags(List<String> flags) { this.flags = flags; }
}
