package com.bank.common.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class ConfirmRequest {

    @NotBlank(message = "事务编号不能为空")
    @Size(max = 64, message = "事务编号长度不能超过 64")
    private String txNo;

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }
}
