package com.bank.transaction.scheduler;

import com.bank.transaction.service.ReconciliationService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 自动对账定时任务（T30）。
 * 每日 01:05 对前一日交易跑对账（外部源通常 T+1 提供全量数据），ShedLock 保证多实例只跑一个。
 * reconciliation.auto-enabled=false 可关闭（默认开启）。
 * 手动触发仍走 POST /api/reconciliation/run（当日）。
 */
@Component
public class ReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationScheduler.class);

    private final ReconciliationService reconciliationService;
    private final boolean autoEnabled;

    public ReconciliationScheduler(ReconciliationService reconciliationService,
                                   @Value("${reconciliation.auto-enabled:true}") boolean autoEnabled) {
        this.reconciliationService = reconciliationService;
        this.autoEnabled = autoEnabled;
    }

    @Scheduled(cron = "${reconciliation.cron:0 5 1 * * ?}")
    @SchedulerLock(name = "dailyReconciliation", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void runDailyReconciliation() {
        if (!autoEnabled) {
            return;
        }
        LocalDate yesterday = LocalDate.now().minusDays(1);
        try {
            ReconciliationService.ReconResult result = reconciliationService.runReconciliation(yesterday);
            log.info("自动对账完成: date={}, local={}, external={}, diffs={}",
                    yesterday, result.getTotalLocal(), result.getTotalExternal(), result.getDiffCount());
            if (result.getDiffCount() > 0) {
                log.warn("ALERT: {} 对账发现 {} 笔差异，请通过 /api/reconciliation/diffs 查询并处理",
                        yesterday, result.getDiffCount());
            }
        } catch (Exception e) {
            log.error("自动对账失败: date={}", yesterday, e);
        }
    }
}
