package com.bank.transaction.reconciliation;

import com.bank.transaction.entity.TransactionLog;
import com.bank.transaction.mapper.TransactionLogMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 模拟外部数据源（T8 默认）：保留原 Random 造数逻辑制造演示差异。
 * 自治地查询本地流水，构造"大部分一致、少量差异"的外部数据，便于演示对账。
 * 切到真实环境时替换为 FileExternalTransactionSource / ApiExternalTransactionSource 即可。
 */
@Component("mockExternalTransactionSource")
public class MockExternalTransactionSource implements ExternalTransactionSource {

    private final TransactionLogMapper txLogMapper;

    public MockExternalTransactionSource(TransactionLogMapper txLogMapper) {
        this.txLogMapper = txLogMapper;
    }

    @Override
    public Map<String, BigDecimal> fetchExternalTransactions(LocalDate date) {
        // T30: 与对账主流程同口径——按 DEBIT 单边金额（正值）造数，演示差异特征不变
        Map<String, BigDecimal> localMap = txLogMapper.selectLogsByDate(date).stream()
                .filter(log -> "DEBIT".equals(log.getType()))
                .collect(Collectors.toMap(
                        TransactionLog::getTxNo,
                        log -> log.getAmount() == null ? BigDecimal.ZERO : log.getAmount().abs(),
                        (a, b) -> a));

        Map<String, BigDecimal> mock = new HashMap<>();
        Random random = new Random();
        for (Map.Entry<String, BigDecimal> entry : localMap.entrySet()) {
            String txNo = entry.getKey();
            BigDecimal amount = entry.getValue();
            if (random.nextDouble() < 0.1) continue;                          // 10% 漏掉 → LONG
            if (random.nextDouble() < 0.05) amount = amount.add(new BigDecimal("0.50")); // 5% 金额差
            mock.put(txNo, amount);
        }
        if (random.nextDouble() < 0.05 && !localMap.isEmpty()) {
            mock.put("EXT_" + UUID.randomUUID(), new BigDecimal("100.00"));  // 额外一笔 → SHORT
        }
        return mock;
    }
}
