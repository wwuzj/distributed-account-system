package com.bank.transaction.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 外部交易数据源抽象（T8）。
 * 解耦对账逻辑与具体外部数据获取方式：可切换为对账文件、对方系统 API、对账中间库等。
 */
public interface ExternalTransactionSource {

    /**
     * 拉取指定日期的外部系统交易（txNo -> 净额）
     */
    Map<String, BigDecimal> fetchExternalTransactions(LocalDate date);
}
