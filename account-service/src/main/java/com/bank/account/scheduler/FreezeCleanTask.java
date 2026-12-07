package com.bank.account.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bank.account.entity.AccountFreeze;
import com.bank.account.mapper.AccountFreezeMapper;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

/**
 * TCC 冻结记录清理定时任务
 * 定期删除已到达终态（CONFIRMED/CANCELLED/REDO）且超过保留期的 account_freeze 记录，
 * 防止防悬挂记录与历史冻结记录导致表无限膨胀。
 *
 * 注意：
 * - REDO（空悬挂拦截）记录必须保留到迟到的 Try 不可能再到达之后才能删除，
 *   否则迟到 Try 会成功冻结资金且不再有 Cancel 到来，造成资金悬挂。
 *   保留期（默认 7 天）远大于任何 Try 的超时重试窗口，可安全删除。
 * - FROZEN（中间态）记录不清理，由 transaction-service 的补偿任务推进到终态。
 *
 * T28 加固：
 * - @SchedulerLock（ShedLock）：原先无分布式锁，多实例部署时每天凌晨各实例重复执行；
 * - 分批删除（每批 500 条）：原先单条 DELETE 全量删，表大时长事务持大量行锁；
 *   配合 (status, create_time) 索引避免全表扫描（见 init.sql）。
 */
@Component
public class FreezeCleanTask {

    private static final Logger log = LoggerFactory.getLogger(FreezeCleanTask.class);
    private static final int BATCH_SIZE = 500;

    private final AccountFreezeMapper freezeMapper;
    private final int retentionDays;

    public FreezeCleanTask(AccountFreezeMapper freezeMapper,
                           @Value("${freeze-clean.retention-days:7}") int retentionDays) {
        this.freezeMapper = freezeMapper;
        this.retentionDays = retentionDays;
    }

    /**
     * 每天凌晨 3 点执行，分批删除保留期之前已终态的冻结记录。
     */
    @Scheduled(cron = "${freeze-clean.cron:0 0 3 * * ?}")
    @SchedulerLock(name = "freezeCleanTask", lockAtMostFor = "25m", lockAtLeastFor = "1m")
    public void cleanFinishedFreezeRecords() {
        LocalDateTime deadline = LocalDateTime.now().minusDays(retentionDays);
        long totalDeleted = 0;
        while (true) {
            List<AccountFreeze> batch = freezeMapper.selectList(new LambdaQueryWrapper<AccountFreeze>()
                    .in(AccountFreeze::getStatus, Arrays.asList("CONFIRMED", "CANCELLED", "REDO"))
                    .lt(AccountFreeze::getCreateTime, deadline)
                    .orderByAsc(AccountFreeze::getId)
                    .last("LIMIT " + BATCH_SIZE));
            if (batch.isEmpty()) {
                break;
            }
            freezeMapper.deleteBatchIds(batch.stream().map(AccountFreeze::getId).toList());
            totalDeleted += batch.size();
            if (batch.size() < BATCH_SIZE) {
                break;
            }
        }
        log.info("冻结记录清理完成: 删除 {} 条终态记录 (create_time < {})", totalDeleted, deadline);
    }
}
