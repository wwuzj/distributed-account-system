package com.bank.common.enums;

/**
 * 风控规则命中标记与风险分权重（T33 唯一定义）。
 * 原先 RiskTools 与 RuleEngine 各维护一份权重常量（60/25/20/5），改一处漏一处，统一收敛到 common。
 */
public enum RiskFlag {

    BLACKLIST(60),
    HIGH_AMOUNT(25),
    HIGH_FREQ(20),
    UNKNOWN(5);

    private final int score;

    RiskFlag(int score) {
        this.score = score;
    }

    public int getScore() {
        return score;
    }

    /** 按标记名取权重，未知标记按 UNKNOWN 计 */
    public static RiskFlag of(String flag) {
        if (flag != null) {
            for (RiskFlag f : values()) {
                if (f.name().equals(flag)) {
                    return f;
                }
            }
        }
        return UNKNOWN;
    }

    /** 根据命中标记列表计算风险分（0-100，封顶 100） */
    public static int calculateScore(Iterable<String> flags) {
        if (flags == null) {
            return 0;
        }
        int score = 0;
        for (String flag : flags) {
            score += of(flag).getScore();
        }
        return Math.min(score, 100);
    }
}
