package com.bank.transaction.rule;

/**
 * 风控规则执行结果
 */
public class RiskRuleResult {

    private final java.util.List<String> flags = new java.util.ArrayList<>();

    public java.util.List<String> getFlags() {
        return flags;
    }

    public void addFlag(String flag) {
        if (!flags.contains(flag)) {
            flags.add(flag);
        }
    }

    public boolean hasFlag(String flag) {
        return flags.contains(flag);
    }

    public boolean isEmpty() {
        return flags.isEmpty();
    }
}
