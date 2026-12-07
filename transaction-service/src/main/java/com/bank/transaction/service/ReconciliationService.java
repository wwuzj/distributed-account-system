package com.bank.transaction.service;

import com.bank.common.dto.DailyDiffDto;
import com.bank.transaction.entity.DailyDiff;
import com.bank.transaction.entity.TransactionLog;
import com.bank.transaction.mapper.DailyDiffMapper;
import com.bank.transaction.mapper.TransactionLogMapper;
import com.bank.transaction.reconciliation.ExternalTransactionSource;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 对账服务
 * 比对本地交易流水和外部系统交易流水，记录差异。
 * T8 改造：外部数据获取抽象为 ExternalTransactionSource（可切换 mock / 文件 / API），
 * 差异写入改为批量 insertBatch，避免逐条 insert 的 DB 往返开销。
 *
 * T22：移除方法级 @Transactional（dynamic-datasource 下跨库事务 @DS 切换失效），
 * 对账是幂等可重跑的批处理，拆为"读流水 + 批量写差异"两段即可。
 * T28：同日重跑幂等（先清后插 + uk_recon_tx 唯一约束）；insertBatch 按 500 分片防超包。
 * T30：比较口径修正为"单边出金金额"（本地取 DEBIT 流水绝对值 vs 外部单边金额；
 * 原净额口径本地恒为 0，被 mock 同源造数掩盖，接真实源后必全量误报 AMOUNT）；
 * 差异新增处理状态（PENDING/CONFIRMED/IGNORED）与 resolve 出口；未知数据源配置 fail-fast。
 */
@Service
public class ReconciliationService {

    private static final int INSERT_BATCH_SIZE = 500;

    private final TransactionLogMapper txLogMapper;
    private final DailyDiffMapper dailyDiffMapper;
    private final ExternalTransactionSource externalSource;

    public ReconciliationService(TransactionLogMapper txLogMapper,
                                 DailyDiffMapper dailyDiffMapper,
                                 Map<String, ExternalTransactionSource> sources,
                                 @Value("${reconciliation.source:mock}") String sourceName) {
        this.txLogMapper = txLogMapper;
        this.dailyDiffMapper = dailyDiffMapper;
        // T30: 未知数据源配置 fail-fast——原先静默回退 mock，配置拼错时用 mock 数据制造假差异
        ExternalTransactionSource source = sources.get(sourceName + "ExternalTransactionSource");
        if (source == null) {
            throw new IllegalStateException("未知的对账数据源配置 reconciliation.source=" + sourceName
                    + "，可用实现: " + sources.keySet());
        }
        this.externalSource = source;
    }

    public static class ReconResult {
        private int totalLocal;
        private int totalExternal;
        private int diffCount;
        private String message;

        public ReconResult(int totalLocal, int totalExternal, int diffCount, String message) {
            this.totalLocal = totalLocal;
            this.totalExternal = totalExternal;
            this.diffCount = diffCount;
            this.message = message;
        }

        public int getTotalLocal() { return totalLocal; }
        public int getTotalExternal() { return totalExternal; }
        public int getDiffCount() { return diffCount; }
        public String getMessage() { return message; }
    }

    /**
     * 执行当日对账
     */
    public ReconResult runReconciliationToday() {
        return runReconciliation(LocalDate.now());
    }

    /**
     * 执行指定日期对账
     * 流程：
     * 1. 拉取本系统当日已确认交易流水（单边出金口径）
     * 2. 通过 ExternalTransactionSource 获取外部系统交易（实现可切换）
     * 3. 逐笔比对
     * 4. 同日先清后插（幂等重跑），差异分片批量写入 daily_diff 表
     */
    public ReconResult runReconciliation(LocalDate reconDate) {
        // 1. 拉取本系统当日流水（按 txNo 取 DEBIT 单边金额，与外部口径一致）
        Map<String, BigDecimal> localMap = getLocalTransactions(reconDate);

        // 2. 获取外部系统数据（T8：经数据源抽象，可切换 mock / 文件 / API）
        Map<String, BigDecimal> externalMap = externalSource.fetchExternalTransactions(reconDate);

        // 3. 比对差异
        List<DailyDiff> diffs = compare(reconDate, localMap, externalMap);

        // 4. T28: 同日重跑幂等——只清未处理(PENDING)差异后重插；已处理(CONFIRMED/IGNORED)的差异
        //    通过 INSERT IGNORE + uk_recon_tx 保留，重跑不丢失处理进度
        dailyDiffMapper.delete(new LambdaQueryWrapper<DailyDiff>()
                .eq(DailyDiff::getReconDate, reconDate)
                .eq(DailyDiff::getStatus, "PENDING"));
        for (int i = 0; i < diffs.size(); i += INSERT_BATCH_SIZE) {
            dailyDiffMapper.insertBatch(diffs.subList(i, Math.min(i + INSERT_BATCH_SIZE, diffs.size())));
        }

        return new ReconResult(
                localMap.size(),
                externalMap.size(),
                diffs.size(),
                "对账完成，发现 " + diffs.size() + " 笔差异"
        );
    }

    /**
     * 查询指定日期的对账差异列表（供对账 Agent 调用）
     */
    public List<DailyDiffDto> queryDiffsByDate(LocalDate reconDate) {
        return dailyDiffMapper.selectByDate(reconDate).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    /**
     * 查询单条对账差异详情（供对账 Agent 调用）
     */
    public DailyDiffDto queryDiffById(Long id) {
        DailyDiff diff = dailyDiffMapper.selectById(id);
        return diff == null ? null : toDto(diff);
    }

    /**
     * T30: 差异处理出口——确认（差异属实，已线下处理）或忽略（误报）。
     * 仅 PENDING 状态可处理，重复处理返回 false。
     */
    public boolean resolveDiff(Long id, boolean confirmed, String handler) {
        DailyDiff diff = dailyDiffMapper.selectById(id);
        if (diff == null) {
            throw new IllegalArgumentException("差异记录不存在: " + id);
        }
        if (!"PENDING".equals(diff.getStatus())) {
            return false;
        }
        diff.setStatus(confirmed ? "CONFIRMED" : "IGNORED");
        diff.setHandler(handler == null || handler.isBlank() ? "anonymous" : handler);
        diff.setHandleTime(LocalDateTime.now());
        return dailyDiffMapper.updateById(diff) > 0;
    }

    /**
     * T30: 统计指定日期未处理差异数（供告警/看板）
     */
    public long countPendingDiffs(LocalDate reconDate) {
        return dailyDiffMapper.selectByDate(reconDate).stream()
                .filter(d -> "PENDING".equals(d.getStatus()))
                .count();
    }

    private DailyDiffDto toDto(DailyDiff diff) {
        DailyDiffDto dto = new DailyDiffDto();
        dto.setId(diff.getId());
        dto.setReconDate(diff.getReconDate() == null ? null : diff.getReconDate().toString());
        dto.setTxNo(diff.getTxNo());
        dto.setDiffType(diff.getDiffType());
        dto.setLocalAmount(diff.getLocalAmount());
        dto.setExternalAmount(diff.getExternalAmount());
        dto.setStatus(diff.getStatus());
        return dto;
    }

    /**
     * 获取本系统当日交易（T30 单边口径修正）：
     * 按 txNo 取 DEBIT（出金）流水的绝对金额。原实现按净额汇总（DEBIT+CREDIT 相加恒为 0），
     * 与外部单边金额口径不匹配，接真实数据源后所有交易都会误报 AMOUNT 差异。
     */
    private Map<String, BigDecimal> getLocalTransactions(LocalDate reconDate) {
        List<TransactionLog> logs = txLogMapper.selectLogsByDate(reconDate);
        return logs.stream()
                .filter(log -> "DEBIT".equals(log.getType()))
                .collect(Collectors.toMap(
                        TransactionLog::getTxNo,
                        log -> log.getAmount() == null ? BigDecimal.ZERO : log.getAmount().abs(),
                        (a, b) -> a));
    }

    /**
     * 比对两个 Map，返回差异列表（单边口径：正值=出金金额）
     */
    private List<DailyDiff> compare(LocalDate reconDate,
                                    Map<String, BigDecimal> localMap,
                                    Map<String, BigDecimal> externalMap) {
        List<DailyDiff> diffs = new ArrayList<>();

        // 检查本地有但外部没有 → LONG
        for (Map.Entry<String, BigDecimal> entry : localMap.entrySet()) {
            String txNo = entry.getKey();
            BigDecimal localAmt = entry.getValue();
            if (!externalMap.containsKey(txNo)) {
                diffs.add(new DailyDiff(reconDate, txNo, "LONG", localAmt, null));
            } else {
                BigDecimal externalAmt = externalMap.get(txNo);
                if (localAmt.compareTo(externalAmt) != 0) {
                    diffs.add(new DailyDiff(reconDate, txNo, "AMOUNT", localAmt, externalAmt));
                }
            }
        }

        // 检查外部有但本地没有 → SHORT
        for (Map.Entry<String, BigDecimal> entry : externalMap.entrySet()) {
            String txNo = entry.getKey();
            BigDecimal externalAmt = entry.getValue();
            if (!localMap.containsKey(txNo)) {
                diffs.add(new DailyDiff(reconDate, txNo, "SHORT", null, externalAmt));
            }
        }

        return diffs;
    }
}
