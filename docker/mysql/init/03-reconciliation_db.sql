-- ============================================
-- 对账数据库初始化脚本 (reconciliation_db)
-- ============================================

CREATE DATABASE IF NOT EXISTS reconciliation_db
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_general_ci;

USE reconciliation_db;

-- 日对账差异表
CREATE TABLE IF NOT EXISTS daily_diff (
    id              BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    recon_date      DATE            NOT NULL COMMENT '对账日期',
    tx_no           VARCHAR(64)         COMMENT '交易流水号',
    diff_type       VARCHAR(16)     NOT NULL COMMENT '差异类型: LONG(本地有)/SHORT(外部有)/AMOUNT(金额)',
    local_amount    DECIMAL(18,2)       COMMENT '本地金额(单边出金口径)',
    external_amount DECIMAL(18,2)       COMMENT '外部金额(单边口径)',
    status          VARCHAR(16)     NOT NULL DEFAULT 'PENDING' COMMENT '处理状态: PENDING/CONFIRMED/IGNORED(T30)',
    handler         VARCHAR(64)         NULL COMMENT '处理人(T30)',
    handle_time     DATETIME            NULL COMMENT '处理时间(T30)',
    create_time     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    -- T28: 同日重跑对账不重复插差异(配合先清后插幂等)
    UNIQUE KEY uk_recon_tx (recon_date, tx_no),
    KEY idx_recon_date (recon_date),
    KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='日对账差异表';
