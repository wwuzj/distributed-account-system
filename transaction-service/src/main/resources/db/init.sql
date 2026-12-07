-- ============================================
-- 交易数据库初始化脚本 (transaction_db)
-- ============================================

CREATE DATABASE IF NOT EXISTS transaction_db
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_general_ci;

USE transaction_db;

-- 事务表
CREATE TABLE IF NOT EXISTS transaction (
    id              BIGINT          NOT NULL COMMENT '主键ID',
    tx_no           VARCHAR(64)     NOT NULL COMMENT '事务编号',
    from_account_no VARCHAR(32)     NOT NULL COMMENT '出金账号',
    to_account_no   VARCHAR(32)     NOT NULL COMMENT '入金账号',
    amount          DECIMAL(18,2)   NOT NULL COMMENT '交易金额',
    status          VARCHAR(20)     NOT NULL DEFAULT 'PROCESSING' COMMENT '状态: PROCESSING/TRYING/CONFIRMED/CANCELLED/CONFIRM_FAILED/PENDING_REVIEW/BLOCKED/COMPENSATION_EXHAUSTED',
    risk_result     VARCHAR(1024)   NULL COMMENT '风控评估结果(JSON)',
    fail_reason     VARCHAR(255)    NULL COMMENT '失败/拦截原因(T21)',
    risk_sent_time  DATETIME        NULL COMMENT '异步风控命令发送时间(T27,超时判定锚点)',
    risk_flags      VARCHAR(128)    NULL COMMENT '规则命中标记(逗号分隔,T27,超时重发时还原)',
    compensation_count INT          NOT NULL DEFAULT 0 COMMENT '补偿重试次数',
    version         INT             NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_time     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    -- T17: tx_no 唯一约束——DB 兜底幂等真正落地(Redis 键过期后并发提交也不会重复落库)
    UNIQUE KEY uk_tx_no (tx_no),
    KEY idx_from_account (from_account_no),
    KEY idx_to_account (to_account_no),
    -- T28: 补偿任务按 status+update_time 扫描,原无匹配索引导致每分钟全表扫描
    KEY idx_status_update (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事务表';

-- 交易流水表
CREATE TABLE IF NOT EXISTS transaction_log (
    id              BIGINT          NOT NULL COMMENT '主键ID',
    tx_no           VARCHAR(64)     NOT NULL COMMENT '事务编号',
    account_no      VARCHAR(32)     NOT NULL COMMENT '账号',
    amount          DECIMAL(18,2)   NOT NULL COMMENT '金额(正=入金,负=出金)',
    type            VARCHAR(16)     NOT NULL COMMENT '类型: DEBIT(出金)/CREDIT(入金)',
    counterpart_account_no VARCHAR(32) NOT NULL COMMENT '对手账号',
    create_time     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    -- T17: (tx_no, type) 唯一约束——重复消费/补偿重试不会重复写流水(一借一贷各一条)
    UNIQUE KEY uk_tx_no_type (tx_no, type),
    KEY idx_account_no (account_no),
    -- T28: 对账按日期扫流水,原无 create_time 索引导致对账日全表扫描
    KEY idx_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='交易流水表';

-- ShedLock 分布式定时锁表（T5）：保证多实例部署时补偿任务只由一个实例执行
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)   NOT NULL COMMENT '锁名称',
    lock_until TIMESTAMP(3)  NOT NULL COMMENT '锁释放时间',
    locked_at  TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '加锁时间',
    locked_by  VARCHAR(255)  NOT NULL COMMENT '持有锁的实例',
    PRIMARY KEY (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='ShedLock 分布式定时锁';


