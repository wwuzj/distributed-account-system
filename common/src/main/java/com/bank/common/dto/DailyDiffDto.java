package com.bank.common.dto;

import java.math.BigDecimal;

/**
 * 对账差异数据传输对象（transaction-service -> ai-service）
 * 用于对账 Agent 通过 Function Calling 查询差异明细。
 * diffType: LONG（本地有外部无） | SHORT（外部有本地无） | AMOUNT（金额不一致）
 */
public class DailyDiffDto {

    private Long id;
    private String reconDate;
    private String txNo;
    private String diffType;
    private BigDecimal localAmount;
    private BigDecimal externalAmount;
    /** T30: 处理状态 PENDING/CONFIRMED/IGNORED */
    private String status;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getReconDate() { return reconDate; }
    public void setReconDate(String reconDate) { this.reconDate = reconDate; }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getDiffType() { return diffType; }
    public void setDiffType(String diffType) { this.diffType = diffType; }

    public BigDecimal getLocalAmount() { return localAmount; }
    public void setLocalAmount(BigDecimal localAmount) { this.localAmount = localAmount; }

    public BigDecimal getExternalAmount() { return externalAmount; }
    public void setExternalAmount(BigDecimal externalAmount) { this.externalAmount = externalAmount; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
