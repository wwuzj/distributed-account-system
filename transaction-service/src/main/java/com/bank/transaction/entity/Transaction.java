package com.bank.transaction.entity;

import com.baomidou.mybatisplus.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("transaction")
public class Transaction {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String txNo;
    private String fromAccountNo;
    private String toAccountNo;
    private BigDecimal amount;
    private String status;

    /**
     * 乐观锁版本号（MyBatis-Plus @Version）。
     * insert 时由 MP 自动置 1；update 时自动叠加并追加 where version=? 条件，
     * 用于补偿任务多实例并发推进状态时的防重复更新。
     */
    @Version
    private Integer version;

    /**
     * 补偿重试次数：补偿任务每推进失败一次 +1，超过上限转告警态不再自动补偿（防无限重试）
     */
    private Integer compensationCount;

    /**
     * 风控评估结果（JSON 字符串）
     */
    private String riskResult;

    /**
     * 失败/拦截原因（T21）：终态可追溯，不再只存在于日志里
     */
    private String failReason;

    /**
     * 异步风控命令发送时间（T27）：超时判定锚点。
     * 原先用 update_time 代理，任何无关状态更新都会重置 5min 超时窗口。
     */
    private LocalDateTime riskSentTime;

    /**
     * 规则命中标记（T27，逗号分隔）：异步风控超时重发评估命令时还原原始 flags。
     */
    private String riskFlags;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getFromAccountNo() { return fromAccountNo; }
    public void setFromAccountNo(String fromAccountNo) { this.fromAccountNo = fromAccountNo; }

    public String getToAccountNo() { return toAccountNo; }
    public void setToAccountNo(String toAccountNo) { this.toAccountNo = toAccountNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    public Integer getCompensationCount() { return compensationCount; }
    public void setCompensationCount(Integer compensationCount) { this.compensationCount = compensationCount; }

    public String getRiskResult() { return riskResult; }
    public void setRiskResult(String riskResult) { this.riskResult = riskResult; }

    public String getFailReason() { return failReason; }
    public void setFailReason(String failReason) { this.failReason = failReason; }

    public LocalDateTime getRiskSentTime() { return riskSentTime; }
    public void setRiskSentTime(LocalDateTime riskSentTime) { this.riskSentTime = riskSentTime; }

    public String getRiskFlags() { return riskFlags; }
    public void setRiskFlags(String riskFlags) { this.riskFlags = riskFlags; }

    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }

    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}
