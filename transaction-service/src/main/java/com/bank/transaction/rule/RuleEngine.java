package com.bank.transaction.rule;

import com.bank.common.dto.TransferRequest;
import com.bank.common.enums.RiskFlag;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 风控规则引擎
 * 输入：TransferRequest
 * 输出：RiskRuleResult（命中的 flag 列表）
 *
 * 内置规则：
 * - HIGH_AMOUNT: 单笔金额超过阈值
 * - HIGH_FREQ:   时间窗口内交易笔数超过阈值
 * - BLACKLIST:   出入金任一账户在黑名单中
 *
 * 从 ai-service 迁移至 transaction-service，使规则引擎在交易服务本地同步执行（<10ms），
 * 不再需要 HTTP 调用 ai-service 触发规则评估。
 *
 * T25：高频统计改由 {@link FrequencyCounter} 承担（默认 Redis ZSet 滑动窗口——
 * 原内存实现 ArrayDeque 非线程安全、条目永不清理、多实例各自计数）。
 * T33：风险分权重统一收敛到 common 的 {@link RiskFlag}（与 ai-service RiskTools 共用唯一定义）。
 */
@Component
public class RuleEngine {

    private final RuleConfig config;
    private final FrequencyCounter frequencyCounter;

    public RuleEngine(RuleConfig config, FrequencyCounter frequencyCounter) {
        this.config = config;
        this.frequencyCounter = frequencyCounter;
    }

    public RiskRuleResult evaluate(TransferRequest request) {
        return evaluate(request, LocalDateTime.now());
    }

    public RiskRuleResult evaluate(TransferRequest request, LocalDateTime now) {
        RiskRuleResult result = new RiskRuleResult();

        // 规则 1：大额交易
        BigDecimal threshold = BigDecimal.valueOf(config.getHighAmountThreshold());
        if (request.getAmount() != null && request.getAmount().compareTo(threshold) > 0) {
            result.addFlag("HIGH_AMOUNT");
        }

        // 规则 2：黑名单
        if (config.getBlacklistAccounts().contains(request.getFromAccountNo())
                || config.getBlacklistAccounts().contains(request.getToAccountNo())) {
            result.addFlag("BLACKLIST");
        }

        // 规则 3：高频——记录本次并返回窗口内笔数（含本次）。
        // 原语义为"记录前窗口内已达 max 笔则标记"，等价于含本次后 count > max。
        int windowCount = frequencyCounter.recordAndCount(request.getFromAccountNo(), now);
        if (windowCount > config.getHighFreqMaxCount()) {
            result.addFlag("HIGH_FREQ");
        }

        return result;
    }

    /**
     * 清理频次统计，便于测试使用
     */
    public void resetFrequencyStats() {
        frequencyCounter.reset();
    }

    /**
     * 根据规则引擎命中的 flags 计算风险分（0-100），分越高越危险。
     * 权重唯一定义见 {@link RiskFlag#calculateScore}。
     */
    public int calculateRiskScore(List<String> flags) {
        return RiskFlag.calculateScore(flags);
    }
}

