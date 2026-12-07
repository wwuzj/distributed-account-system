package com.bank.transaction.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 日对账差异记录
 */
@Data
@TableName("daily_diff")
public class DailyDiff {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 对账日期
     */
    private LocalDate reconDate;

    /**
     * 交易流水号
     */
    private String txNo;

    /**
     * 差异类型：
     * LONG - 本地有，外部没有
     * SHORT - 外部有，本地没有
     * AMOUNT - 金额不一致
     */
    private String diffType;

    /**
     * 本地金额
     */
    private BigDecimal localAmount;

    /**
     * 外部金额
     */
    private BigDecimal externalAmount;

    /**
     * 处理状态：PENDING（待处理）/ CONFIRMED（已确认）/ IGNORED（已忽略）——T30 差异处理出口
     */
    private String status;

    /**
     * 处理人（T30）
     */
    private String handler;

    /**
     * 处理时间（T30）
     */
    private LocalDateTime handleTime;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    public DailyDiff() {
    }

    public DailyDiff(LocalDate reconDate, String txNo, String diffType,
                     BigDecimal localAmount, BigDecimal externalAmount) {
        this.reconDate = reconDate;
        this.txNo = txNo;
        this.diffType = diffType;
        this.localAmount = localAmount;
        this.externalAmount = externalAmount;
        this.createTime = LocalDateTime.now();
    }
}
