package com.bank.common.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 风控评估命令（MQ 消息，transaction-service -> ai-service）
 * 中风险交易冻结资金后，由 transaction-service 异步发送此命令，
 * ai-service 消费后调 LLM 评估，再通过 RiskResultCommand 回写结果。
 */
public class RiskAssessCommand {

    private String txNo;
    private String fromAccountNo;
    private String toAccountNo;
    private BigDecimal amount;
    private List<String> flags = new ArrayList<>();

    public RiskAssessCommand() {
    }

    public RiskAssessCommand(String txNo, String fromAccountNo, String toAccountNo,
                            BigDecimal amount, List<String> flags) {
        this.txNo = txNo;
        this.fromAccountNo = fromAccountNo;
        this.toAccountNo = toAccountNo;
        this.amount = amount;
        this.flags = flags == null ? new ArrayList<>() : flags;
    }

    public String getTxNo() { return txNo; }
    public void setTxNo(String txNo) { this.txNo = txNo; }

    public String getFromAccountNo() { return fromAccountNo; }
    public void setFromAccountNo(String fromAccountNo) { this.fromAccountNo = fromAccountNo; }

    public String getToAccountNo() { return toAccountNo; }
    public void setToAccountNo(String toAccountNo) { this.toAccountNo = toAccountNo; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public List<String> getFlags() { return flags; }
    public void setFlags(List<String> flags) { this.flags = flags; }
}
