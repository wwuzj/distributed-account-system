package com.bank.ai.agent.model;

import java.math.BigDecimal;

/**
 * 待风控评估的交易信息
 */
public class TransactionInfo {

    private String txNo;
    private String fromAccountNo;
    private String toAccountNo;
    private BigDecimal amount;

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getFromAccountNo() { return fromAccountNo; }
    public void setFromAccountNo(String fromAccountNo) { this.fromAccountNo = fromAccountNo; }

    public String getToAccountNo() { return toAccountNo; }
    public void setToAccountNo(String toAccountNo) { this.toAccountNo = toAccountNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
}
