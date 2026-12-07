package com.bank.common.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 风控评估响应（ai-service -> transaction-service）
 * decision: PASS | MANUAL_REVIEW | BLOCK
 */
public class RiskAssessResponse {

    private String decision;
    private String reason;
    private double confidence;
    private int riskScore;
    private List<String> flags = new ArrayList<>();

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
