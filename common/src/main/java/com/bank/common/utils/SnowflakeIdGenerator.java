package com.bank.common.utils;

import cn.hutool.core.lang.Snowflake;
import cn.hutool.core.util.IdUtil;

/**
 * 雪花ID生成器
 * T14 改造：支持实例化并配置 workerId/datacenterId，避免多实例部署时 ID 碰撞。
 * 默认静态便捷方法保留向后兼容（account-service 等现有调用方无需改动），
 * 但多实例场景下应通过注入实例并配置独立 workerId 使用。
 */
public class SnowflakeIdGenerator {

    private final Snowflake snowflake;

    public SnowflakeIdGenerator() {
        this(1, 1);
    }

    public SnowflakeIdGenerator(long workerId, long datacenterId) {
        this.snowflake = IdUtil.getSnowflake(workerId, datacenterId);
    }

    public long nextId() {
        return snowflake.nextId();
    }

    /** 实例方法（T14）：注入实例调用，workerId 可配置 */
    public String generateIdStr() {
        return String.valueOf(snowflake.nextId());
    }

    // 向后兼容：默认静态便捷方法（workerId=1, datacenterId=1）。
    // 新代码请注入实例以配置独立 workerId（见 transaction-service SnowflakeConfig）。
    private static final SnowflakeIdGenerator DEFAULT = new SnowflakeIdGenerator(1, 1);
    public static String nextIdStr() {
        return DEFAULT.nextIdStr();
    }
}
