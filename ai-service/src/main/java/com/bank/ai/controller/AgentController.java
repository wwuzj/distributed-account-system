package com.bank.ai.controller;

import com.bank.ai.agent.ReconAgent;
import com.bank.ai.agent.RiskAgent;
import com.bank.ai.agent.model.RiskDecision;
import com.bank.ai.agent.model.TransactionInfo;
import com.bank.common.dto.ReconQueryRequest;
import com.bank.common.dto.ReconQueryResponse;
import com.bank.common.dto.RiskAssessRequest;
import com.bank.common.dto.RiskAssessResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI Agent 入口
 */
@Tag(name = "AI Agent", description = "风控 Agent 与对账 Agent 接口")
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final RiskAgent riskAgent;
    private final ReconAgent reconAgent;

    public AgentController(RiskAgent riskAgent, ReconAgent reconAgent) {
        this.riskAgent = riskAgent;
        this.reconAgent = reconAgent;
    }

    @Operation(summary = "风控评估", description = "先跑规则引擎，再由风控 Agent 综合分析，返回 PASS/MANUAL_REVIEW/BLOCK")
    @PostMapping("/risk/assess")
    public RiskAssessResponse assess(@RequestBody @Valid RiskAssessRequest request) {
        // 规则引擎已由 transaction-service 本地执行，flags 通过请求传入；此处仅做 LLM 综合分析
        TransactionInfo txInfo = new TransactionInfo();
        txInfo.setTxNo(request.getTxNo());
        txInfo.setFromAccountNo(request.getFromAccountNo());
        txInfo.setToAccountNo(request.getToAccountNo());
        txInfo.setAmount(request.getAmount());
        RiskDecision decision = riskAgent.assess(txInfo, request.getFlags());

        // 转换为响应
        RiskAssessResponse response = new RiskAssessResponse();
        response.setDecision(decision.getDecision());
        response.setReason(decision.getReason());
        response.setConfidence(decision.getConfidence());
        response.setRiskScore(decision.getRiskScore());
        response.setFlags(decision.getFlags());
        return response;
    }

    @Operation(summary = "对账问答", description = "对账 Agent 接收自然语言提问，通过 Function Calling 查询差异并返回回答")
    @PostMapping("/reconciliation/query")
    public ReconQueryResponse reconciliationQuery(@RequestBody @Valid ReconQueryRequest request) {
        String answer = reconAgent.answer(request.getQuestion(), request.getDate());
        return new ReconQueryResponse(answer);
    }
}
