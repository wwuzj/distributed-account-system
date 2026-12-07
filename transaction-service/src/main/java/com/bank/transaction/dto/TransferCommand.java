package com.bank.transaction.dto;

import java.math.BigDecimal;

/**
 * 转账命令消息（T7）：生产者落库后发往 MQ，消费者据此执行 TCC。
 * 字段与原 TransferRequest 对应，但由系统内部流转使用。
 */
public class TransferCommand {

    private String txNo;
    private String fromAccountNo;
    private String toAccountNo;
    private BigDecimal amount;

    public TransferCommand() {
    }

    public TransferCommand(String txNo, String fromAccountNo, String toAccountNo, BigDecimal amount) {
        this.txNo = txNo;
        this.fromAccountNo = fromAccountNo;
        this.toAccountNo = toAccountNo;
        this.amount = amount;
    }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getFromAccountNo() { return fromAccountNo; }
    public void setFromAccountNo(String fromAccountNo) { this.fromAccountNo = fromAccountNo; }

    public String getToAccountNo() { return toAccountNo; }
    public void setToAccountNo(String toAccountNo) { this.toAccountNo = toAccountNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
}
