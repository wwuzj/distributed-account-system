package com.bank.common.utils;

import java.nio.charset.StandardCharsets;

/**
 * RocketMQ 消息体读取工具。
 *
 * <p>背景：{@code Message#getPayload()} 在 RocketMQ 4.x 的部分封装里返回 String，
 * 而在 5.x（rocketmq-client 5.3.2）里返回 byte[]。项目原先直接
 * {@code (String) msg.getPayload()}，在 5.x 上会抛
 * ClassCastException: class [B cannot be cast to class java.lang.String，
 * 导致本地事务 ROLLBACK、转账一律被拒。
 *
 * <p>这里统一做类型兼容，避免各消费端各写一份判断。
 */
public final class MessagePayloads {

    private MessagePayloads() {
    }

    /**
     * 把消息体统一转成 UTF-8 文本。
     *
     * @param payload {@code Message#getPayload()} 的返回值，可能是 byte[]、String 或 null
     * @return 文本内容；入参为 null 时返回 null
     */
    public static String asText(Object payload) {
        if (payload == null) {
            return null;
        }
        if (payload instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        return payload.toString();
    }
}
