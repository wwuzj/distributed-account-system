package com.bank.ai.tool;

/**
 * 风控工具不可用异常（T24）。
 * 工具层失败时抛出而非返回空列表/0——Spring Cache 对异常不缓存，
 * 由 RiskAgent 捕获后在 prompt 中声明"数据不可用"，避免"空历史/账龄 0"伪装成事实污染风控判断。
 */
public class RiskToolUnavailableException extends RuntimeException {

    public RiskToolUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
