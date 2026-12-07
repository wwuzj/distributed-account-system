package com.bank.transaction.rule;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 风控规则阈值配置
 */
@Component
@ConfigurationProperties(prefix = "risk.rules")
public class RuleConfig {

    /**
     * 大额交易阈值
     */
    private long highAmountThreshold = 5000;

    /**
     * 高频检测时间窗口（分钟）
     */
    private int highFreqWindowMinutes = 60;

    /**
     * 高频检测时间窗口内允许的最大笔数
     */
    private int highFreqMaxCount = 10;

    /**
     * 黑名单账户列表
     */
    private List<String> blacklistAccounts = new ArrayList<>();

    public long getHighAmountThreshold() { return highAmountThreshold; }
    public void setHighAmountThreshold(long highAmountThreshold) { this.highAmountThreshold = highAmountThreshold; }

    public int getHighFreqWindowMinutes() { return highFreqWindowMinutes; }
    public void setHighFreqWindowMinutes(int highFreqWindowMinutes) { this.highFreqWindowMinutes = highFreqWindowMinutes; }

    public int getHighFreqMaxCount() { return highFreqMaxCount; }
    public void setHighFreqMaxCount(int highFreqMaxCount) { this.highFreqMaxCount = highFreqMaxCount; }

    public List<String> getBlacklistAccounts() { return blacklistAccounts; }
    public void setBlacklistAccounts(List<String> blacklistAccounts) { this.blacklistAccounts = blacklistAccounts; }
}
