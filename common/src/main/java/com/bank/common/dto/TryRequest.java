package com.bank.common.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * TCC Try 请求（T16 补齐入参校验）。
 */
public class TryRequest {

    @NotBlank(message = "事务编号不能为空")
    @Size(max = 64, message = "事务编号长度不能超过 64")
    private String txNo;

    @NotNull(message = "金额不能为空")
    @DecimalMin(value = "0.01", message = "金额必须大于 0")
    @DecimalMax(value = "999999999999.99", message = "金额超出上限")
    @Digits(integer = 12, fraction = 2, message = "金额整数最多 12 位、小数最多 2 位")
    private BigDecimal amount;

    @NotBlank(message = "冻结类型不能为空")
    @Pattern(regexp = "DEBIT|CREDIT", message = "冻结类型只能是 DEBIT 或 CREDIT")
    private String type;

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
}
