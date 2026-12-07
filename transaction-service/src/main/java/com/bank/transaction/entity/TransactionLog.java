package com.bank.transaction.entity;

import com.baomidou.mybatisplus.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("transaction_log")
public class TransactionLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String txNo;
    private String accountNo;
    private BigDecimal amount;
    private String type;
    private String counterpartAccountNo;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getAccountNo() { return accountNo; }
    public void setAccountNo(String accountNo) { this.accountNo = accountNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getCounterpartAccountNo() { return counterpartAccountNo; }
    public void setCounterpartAccountNo(String counterpartAccountNo) { this.counterpartAccountNo = counterpartAccountNo; }

    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
}
