package com.bank.ai;

import com.bank.ai.agent.ReconAgent;
import com.bank.ai.llm.LlmClient;
import com.bank.ai.tool.ReconTools;
import com.bank.common.dto.DailyDiffDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ReconAgentTest {

    private LlmClient llmClient;
    private ReconTools reconTools;
    private ReconAgent reconAgent;

    @BeforeEach
    void setUp() {
        llmClient = mock(LlmClient.class);
        reconTools = mock(ReconTools.class);
        reconAgent = new ReconAgent(llmClient, reconTools);
    }

    @Test
    void shouldSummarizeWhenLlmUnavailable() {
        when(llmClient.isAvailable()).thenReturn(false);
        when(reconTools.queryDailyDiffs(any())).thenReturn(List.of(
                buildDiff(1L, "LONG", "TX001", new BigDecimal("100"), null),
                buildDiff(2L, "AMOUNT", "TX002", new BigDecimal("50"), new BigDecimal("50.5"))));

        String answer = reconAgent.answer("今天对账有什么问题？", null);

        assertTrue(answer.contains("2 笔"));
        assertTrue(answer.contains("LONG"));
        assertTrue(answer.contains("TX002"));
        verify(llmClient, never()).chat(anyString(), anyString());
    }

    @Test
    void shouldReportNoDiffWhenEmptyAndLlmUnavailable() {
        when(llmClient.isAvailable()).thenReturn(false);
        when(reconTools.queryDailyDiffs(any())).thenReturn(Collections.emptyList());

        String answer = reconAgent.answer("今天对账有什么问题？", null);

        assertEquals("当日对账无差异。", answer);
    }

    @Test
    void shouldReturnLlmAnswerWhenAvailable() {
        when(llmClient.isAvailable()).thenReturn(true);
        when(reconTools.queryDailyDiffs(any())).thenReturn(List.of(
                buildDiff(1L, "LONG", "TX001", new BigDecimal("100"), null)));
        when(llmClient.chat(anyString(), anyString()))
                .thenReturn("今天有 1 笔差异，流水号 TX001，本地有外部无。");

        String answer = reconAgent.answer("今天对账有什么问题？", null);

        assertEquals("今天有 1 笔差异，流水号 TX001，本地有外部无。", answer);
    }

    @Test
    void shouldFallbackToSummarizeWhenLlmThrows() {
        when(llmClient.isAvailable()).thenReturn(true);
        when(reconTools.queryDailyDiffs(any())).thenReturn(List.of(
                buildDiff(3L, "SHORT", "EXT_X", null, new BigDecimal("88"))));
        when(llmClient.chat(anyString(), anyString())).thenThrow(new RuntimeException("LLM 超时"));

        String answer = reconAgent.answer("差异详情", null);

        assertTrue(answer.contains("SHORT"));
        assertTrue(answer.contains("EXT_X"));
    }

    private DailyDiffDto buildDiff(Long id, String type, String txNo,
                                   BigDecimal local, BigDecimal external) {
        DailyDiffDto dto = new DailyDiffDto();
        dto.setId(id);
        dto.setDiffType(type);
        dto.setTxNo(txNo);
        dto.setLocalAmount(local);
        dto.setExternalAmount(external);
        dto.setReconDate("2026-06-22");
        return dto;
    }
}
