package com.bank.common.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 交易历史摘要（transaction-service -> ai-service 风控工具查询返回结构）
 * 由 transaction-service 的 /api/transactions/history 接口返回，供 RiskTools 查询使用。
 */
public class TransactionSummary {

    private String txNo;
    private BigDecimal amount;
    private String counterpartAccountNo;
    private LocalDateTime time;

    public TransactionSummary() {
    }

    public TransactionSummary(String txNo, BigDecimal amount, String counterpartAccountNo, LocalDateTime time) {
        this.txNo = txNo;
        this.amount = amount;
        this.counterpartAccountNo = counterpartAccountNo;
        this.time = time;
    }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getCounterpartAccountNo() { return counterpartAccountNo; }
    public void setCounterpartAccountNo(String counterpartAccountNo) { this.counterpartAccountNo = counterpartAccountNo; }

    public LocalDateTime getTime() { return time; }
    public void setTime(LocalDateTime time) { this.time = time; }
}
