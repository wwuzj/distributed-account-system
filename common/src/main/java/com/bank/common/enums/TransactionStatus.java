package com.bank.common.enums;

/**
 * 交易状态机（T18）。
 * DB 中存储枚举名字符串，与既有数据/接口完全兼容；用于替代散落各处的魔法字符串。
 *
 * 合法流转（推进一律"先条件 UPDATE 抢状态、再做资金动作"，抢不到即退出）：
 * <pre>
 *   PROCESSING    → TRYING | BLOCKED                    （消费者入口抢占 / 规则引擎高风险拦截）
 *   TRYING        → PENDING_REVIEW | CONFIRM_FAILED | CANCELLED
 *   PENDING_REVIEW → TRYING | CONFIRM_FAILED            （拒绝/拦截/超时先回 TRYING 再取消；通过先占 CONFIRM_FAILED 再确认）
 *   CONFIRM_FAILED → CONFIRMED                          （Confirm 已开始未完成，补偿幂等重试）
 *   任意中间态     → COMPENSATION_EXHAUSTED              （补偿超限告警态）
 * </pre>
 *
 * 语义说明：TRYING 表示"Try 已开始"；CONFIRM_FAILED 表示"Confirm 已开始"——
 * 二者既是中间态也是补偿任务的恢复锚点（TRYING→补偿 cancel、CONFIRM_FAILED→补偿重试 confirm）。
 */
public enum TransactionStatus {
    PROCESSING,
    TRYING,
    CONFIRMED,
    CANCELLED,
    CONFIRM_FAILED,
    PENDING_REVIEW,
    BLOCKED,
    COMPENSATION_EXHAUSTED;

    /** 终态：不再被任何任务/接口推进 */
    public boolean isTerminal() {
        return this == CONFIRMED || this == CANCELLED || this == BLOCKED || this == COMPENSATION_EXHAUSTED;
    }
}
