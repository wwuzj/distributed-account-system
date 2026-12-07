package com.bank.transaction.reconciliation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * 文件外部数据源（T8 推荐；T30 按日期路由）：从对账文件（CSV：txNo,amount，每行一笔）读取外部交易。
 * 银行对账普遍以文件形式提供，离线可重放、易回归测试。
 *
 * T30: 优先读取按日期命名的文件（reconciliation.external-file-date-pattern，
 * 默认 classpath:reconciliation/externals-{date}.csv，{date} 替换为 yyyy-MM-dd），
 * 不存在时回退到 reconciliation.external-file-path 指定的通用文件——
 * 原先任何日期都读同一文件，历史重跑对账语义错误。
 */
@Component("fileExternalTransactionSource")
public class FileExternalTransactionSource implements ExternalTransactionSource {

    @Value("${reconciliation.external-file-path:classpath:reconciliation/externals.csv}")
    private Resource externalFile;

    @Value("${reconciliation.external-file-date-pattern:classpath:reconciliation/externals-{date}.csv}")
    private String datePattern;

    private final ResourceLoader resourceLoader;

    public FileExternalTransactionSource(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    @Override
    public Map<String, BigDecimal> fetchExternalTransactions(LocalDate date) {
        Resource resource = resolveResource(date);
        Map<String, BigDecimal> map = new HashMap<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] parts = line.split(",");
                if (parts.length < 2) continue;
                map.put(parts[0].trim(), new BigDecimal(parts[1].trim()));
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取外部对账文件失败: " + resource, e);
        }
        return map;
    }

    private Resource resolveResource(LocalDate date) {
        if (datePattern != null && datePattern.contains("{date}")) {
            Resource dated = resourceLoader.getResource(datePattern.replace("{date}", date.toString()));
            if (dated.exists()) {
                return dated;
            }
        }
        return externalFile;
    }
}
