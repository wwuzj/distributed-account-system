-- ============================================
-- 账户数据库初始化脚本 (account_db)
-- ============================================

CREATE DATABASE IF NOT EXISTS account_db
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_general_ci;

USE account_db;

-- 账户表
CREATE TABLE IF NOT EXISTS account (
    id          BIGINT          NOT NULL COMMENT '主键ID（雪花ID）',
    account_no  VARCHAR(32)     NOT NULL COMMENT '账号',
    user_name   VARCHAR(64)     NOT NULL COMMENT '用户姓名',
    balance     DECIMAL(18,2)   NOT NULL DEFAULT 0.00 COMMENT '账户余额',
    frozen_amount DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '冻结金额',
    status      VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT '账户状态: ACTIVE/FROZEN/CLOSED',
    version     INT             NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_account_no (account_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账户表';

-- 冻结记录表
CREATE TABLE IF NOT EXISTS account_freeze (
    id          BIGINT          NOT NULL COMMENT '主键ID',
    tx_no       VARCHAR(64)     NOT NULL COMMENT '事务编号',
    account_no  VARCHAR(32)     NOT NULL COMMENT '账号',
    amount      DECIMAL(18,2)   NOT NULL DEFAULT 0.00 COMMENT '冻结金额',
    type        VARCHAR(16)     NOT NULL COMMENT '冻结类型: DEBIT(出金)/CREDIT(入金)/REDO(空悬挂)',
    status      VARCHAR(16)     NOT NULL DEFAULT 'FROZEN' COMMENT '状态: FROZEN/CONFIRMED/CANCELLED/REDO',
    create_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    -- T16: (tx_no, account_no) 唯一约束——并发双 Try 重复冻结的最后一道不可绕过防线
    UNIQUE KEY uk_tx_account (tx_no, account_no),
    KEY idx_account_no (account_no),
    -- T28: 冻结清理按 status+create_time 删除,原无匹配索引导致每天全表扫描
    KEY idx_status_create (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账户冻结记录表';

-- ShedLock 分布式定时锁表（T28）：FreezeCleanTask 多实例只跑一个
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)   NOT NULL COMMENT '锁名称',
    lock_until TIMESTAMP(3)  NOT NULL COMMENT '锁释放时间',
    locked_at  TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '加锁时间',
    locked_by  VARCHAR(255)  NOT NULL COMMENT '持有锁的实例',
    PRIMARY KEY (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='ShedLock 分布式定时锁';

