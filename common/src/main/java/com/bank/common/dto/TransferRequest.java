package com.bank.common.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 转账请求（T20 补齐入参边界）。
 * txNo 允许为空：为空时由服务端生成雪花 ID；客户端仅在重试场景携带原 txNo。
 * 金额上限/精度对齐 DECIMAL(18,2)，避免落库溢出走"半消息 ROLLBACK 静默失败"路径。
 */
public class TransferRequest {

    @Size(max = 64, message = "流水号长度不能超过 64")
    private String txNo;

    @NotBlank(message = "转出账户不能为空")
    @Size(max = 32, message = "转出账户长度不能超过 32")
    private String fromAccountNo;

    @NotBlank(message = "转入账户不能为空")
    @Size(max = 32, message = "转入账户长度不能超过 32")
    private String toAccountNo;

    @NotNull(message = "金额不能为空")
    @DecimalMin(value = "0.01", message = "转账金额必须大于 0")
    @DecimalMax(value = "999999999999.99", message = "转账金额超出上限")
    @Digits(integer = 12, fraction = 2, message = "金额整数最多 12 位、小数最多 2 位")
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
