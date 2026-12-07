package com.bank.ai.agent.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 风控决策结果（Agent 结构化输出）
 * decision 取值：
 * - PASS:          放行
 * - MANUAL_REVIEW: 转人工审核
 * - BLOCK:         拦截
 */
public class RiskDecision {

    private String decision;
    private String reason;
    private double confidence;
    private int riskScore;
    private List<String> flags = new ArrayList<>();

    /**
     * T26: 是否为降级决策（LLM 超时/不可用/解析失败的兜底产物）。
     * 降级决策不进缓存——避免 LLM 短暂故障期间产生的降级结果在恢复后仍被复用。
     */
    private boolean fallback;

    public static RiskDecision of(String decision, String reason, double confidence) {
        RiskDecision d = new RiskDecision();
        d.decision = decision;
        d.reason = reason;
        d.confidence = confidence;
        return d;
    }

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

    public boolean isFallback() { return fallback; }
    public void setFallback(boolean fallback) { this.fallback = fallback; }
}
