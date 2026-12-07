package com.bank.transaction.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 交易状态查询响应（T21）：异步受理后调用方凭 txNo 轮询/查询终态。
 */
public class TransactionStatusResponse {

    private String txNo;
    private String status;
    private String fromAccountNo;
    private String toAccountNo;
    private BigDecimal amount;
    /** 风控评估结果（JSON，可能为空） */
    private String riskResult;
    /** 失败/拦截原因（可能为空） */
    private String failReason;
    private Integer compensationCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getFromAccountNo() { return fromAccountNo; }
    public void setFromAccountNo(String fromAccountNo) { this.fromAccountNo = fromAccountNo; }

    public String getToAccountNo() { return toAccountNo; }
    public void setToAccountNo(String toAccountNo) { this.toAccountNo = toAccountNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getRiskResult() { return riskResult; }
    public void setRiskResult(String riskResult) { this.riskResult = riskResult; }

    public String getFailReason() { return failReason; }
    public void setFailReason(String failReason) { this.failReason = failReason; }

    public Integer getCompensationCount() { return compensationCount; }
    public void setCompensationCount(Integer compensationCount) { this.compensationCount = compensationCount; }

    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }

    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}
