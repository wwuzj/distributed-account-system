package com.bank.transaction.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bank.transaction.entity.DailyDiff;
import com.baomidou.dynamic.datasource.annotation.DS;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

@Mapper
@DS("reconciliation")
public interface DailyDiffMapper extends BaseMapper<DailyDiff> {

    /**
     * 查询指定日期的所有对账差异
     */
    default List<DailyDiff> selectByDate(LocalDate reconDate) {
        return selectList(new LambdaQueryWrapper<DailyDiff>()
                .eq(DailyDiff::getReconDate, reconDate)
                .orderByAsc(DailyDiff::getId));
    }

    /**
     * 批量写入对账差异（T8；T28 改 INSERT IGNORE）：
     * 配合 uk_recon_tx(recon_date, tx_no)——同日重跑时已存在的差异行跳过，不重复插入。
     */
    @Insert({
            "<script>",
            "INSERT IGNORE INTO daily_diff (recon_date, tx_no, diff_type, local_amount, external_amount, status, create_time) VALUES",
            "<foreach collection='list' item='d' separator=','>",
            "(#{d.reconDate}, #{d.txNo}, #{d.diffType}, #{d.localAmount}, #{d.externalAmount}, 'PENDING', #{d.createTime})",
            "</foreach>",
            "</script>"
    })
    void insertBatch(@Param("list") List<DailyDiff> list);
}
