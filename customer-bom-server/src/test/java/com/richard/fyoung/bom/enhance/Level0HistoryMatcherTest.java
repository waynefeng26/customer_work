package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomMatchCandidateDO;
import com.richard.fyoung.bom.domain.entity.BomMatchHistoryDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.enhance.Level0HistoryMatcher.HistoryMatchSummary;
import com.richard.fyoung.bom.mapper.BomMatchCandidateMapper;
import com.richard.fyoung.bom.mapper.BomMatchHistoryMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Level0HistoryMatcherTest {

    private BomMatchHistoryMapper historyMapper;
    private BomMatchResultMapper resultMapper;
    private BomMatchCandidateMapper candidateMapper;
    private Level0HistoryMatcher matcher;

    @BeforeEach
    void setUp() {
        historyMapper = mock(BomMatchHistoryMapper.class);
        resultMapper = mock(BomMatchResultMapper.class);
        candidateMapper = mock(BomMatchCandidateMapper.class);
        MpnNormEnhancer mpnNormEnhancer = mock(MpnNormEnhancer.class);
        when(mpnNormEnhancer.normalizeMpn(any())).thenAnswer(inv -> {
            String mpn = inv.getArgument(0);
            return mpn == null ? "" : mpn.strip().toUpperCase().replaceAll("\\s+", "");
        });
        matcher = new Level0HistoryMatcher(historyMapper, resultMapper, candidateMapper, mpnNormEnhancer);
        when(candidateMapper.insert(any(BomMatchCandidateDO.class))).thenReturn(1);
        when(resultMapper.updateById(any(BomMatchResultDO.class))).thenReturn(1);
    }

    // ==================== 单测用例 ====================

    @Test
    void matchByCustMaterialNo_green() {
        BomMatchResultDO gray = grayResult(1L, "MAT-001", null, null, null);
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-001", "CONFIRM"))
            .thenReturn(null);

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(1, summary.getMatchedByCustNo());
        assertEquals(0, summary.getMatchedByMpn());
        assertEquals(0, summary.getMatchedByDesc());

        ArgumentCaptor<BomMatchResultDO> captor = ArgumentCaptor.forClass(BomMatchResultDO.class);
        verify(resultMapper).updateById(captor.capture());
        assertEquals("GREEN", captor.getValue().getRiskLevel());
        assertEquals("[\"R_HIST\"]", captor.getValue().getReasonCodes());
    }

    @Test
    void matchByMpn_green() {
        BomMatchResultDO gray = grayResult(1L, null, "RC0402FR", null, null);
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        // 第 1 次查询（custMaterialNo 为空跳过）不会调用，第 1 次实际调用是 MPN
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-002", "PICK"));

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(0, summary.getMatchedByCustNo());
        assertEquals(1, summary.getMatchedByMpn());
        assertEquals("GREEN", gray.getRiskLevel());
    }

    @Test
    void matchByDescHash_yellow() {
        BomMatchResultDO gray = grayResult(1L, null, null, "10K 0402 电阻", "0402");
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        // custMaterialNo=null(跳过), mpnA=null(跳过), descHash查到
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-003", "CONFIRM"));

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(0, summary.getMatchedByCustNo());
        assertEquals(0, summary.getMatchedByMpn());
        assertEquals(1, summary.getMatchedByDesc());

        ArgumentCaptor<BomMatchResultDO> captor = ArgumentCaptor.forClass(BomMatchResultDO.class);
        verify(resultMapper).updateById(captor.capture());
        assertEquals("YELLOW", captor.getValue().getRiskLevel());
        assertEquals("[\"R_HIST_DESC\"]", captor.getValue().getReasonCodes());
        assertTrue(captor.getValue().getReasonText().contains("请确认"));
    }

    @Test
    void custMaterialNo_takePriority_overMpn() {
        BomMatchResultDO gray = grayResult(1L, "MAT-001", "RC0402FR", null, null);
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        // 第 1 次查询 custMaterialNo 命中
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-BY-CUST", "CONFIRM"));

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(1, summary.getMatchedByCustNo());
        assertEquals(0, summary.getMatchedByMpn());
        assertEquals("HET-BY-CUST", gray.getMaterialCode());
    }

    @Test
    void custMaterialNo_takePriority_overDesc() {
        BomMatchResultDO gray = grayResult(1L, "MAT-001", null, "描述", "封装");
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-BY-CUST", "CONFIRM"));

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(1, summary.getMatchedByCustNo());
        assertEquals(0, summary.getMatchedByDesc());
        assertEquals("GREEN", gray.getRiskLevel());
    }

    @Test
    void mpn_takePriority_overDesc() {
        BomMatchResultDO gray = grayResult(1L, null, "RC0402FR", "描述", "封装");
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        // mpnA 有值，custMaterialNo=null，第 1 次查询是 MPN
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-BY-MPN", "PICK"));

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(1, summary.getMatchedByMpn());
        assertEquals(0, summary.getMatchedByDesc());
        assertEquals("GREEN", gray.getRiskLevel());
    }

    @Test
    void descMatch_reasonCode_R_HIST_DESC() {
        BomMatchResultDO gray = grayResult(1L, null, null, "电容 100nF", "0402");
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("HET-005", "SPECIFY"));

        matcher.matchFromHistory(100L, "CUST-A");

        assertEquals("R_HIST_DESC", extractReasonCode(gray));
    }

    @Test
    void invalidHistory_notMatched() {
        BomMatchResultDO gray = grayResult(1L, "MAT-001", null, null, null);
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        // is_valid=false 的不会被查到（where 条件过滤）
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(0, summary.getMatchedByHistory());
        verify(candidateMapper, never()).insert(any(BomMatchCandidateDO.class));
    }

    @Test
    void noGrayRows_returnZero() {
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(0, summary.getTotalGrayRows());
        assertEquals(0, summary.getMatchedByHistory());
        verifyNoInteractions(historyMapper);
    }

    @Test
    void differentCustomer_notMatched() {
        BomMatchResultDO gray = grayResult(1L, "MAT-001", null, null, null);
        when(resultMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(gray));
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-B");

        assertEquals(0, summary.getMatchedByHistory());
    }

    @Test
    void summaryCountsByMatchType() {
        BomMatchResultDO gray1 = grayResult(1L, "MAT-001", null, null, null);
        BomMatchResultDO gray2 = grayResult(2L, null, "MPN-001", null, null);
        BomMatchResultDO gray3 = grayResult(3L, null, null, "描述A", "0402");
        BomMatchResultDO gray4 = grayResult(4L, null, null, "描述B", "0603");
        when(resultMapper.selectList(any(LambdaQueryWrapper.class)))
            .thenReturn(List.of(gray1, gray2, gray3, gray4));

        // gray1 → custMaterialNo命中, gray2 → MPN命中, gray3 → desc命中, gray4 → 无命中
        when(historyMapper.selectOne(any(LambdaQueryWrapper.class)))
            .thenReturn(historyRecord("H1", "CONFIRM"))   // gray1 custNo
            .thenReturn(historyRecord("H2", "PICK"))       // gray2 MPN
            .thenReturn(historyRecord("H3", "CONFIRM"))    // gray3 desc
            .thenReturn(null);                              // gray4 desc miss

        HistoryMatchSummary summary = matcher.matchFromHistory(100L, "CUST-A");

        assertEquals(4, summary.getTotalGrayRows());
        assertEquals(3, summary.getMatchedByHistory());
        assertEquals(1, summary.getMatchedByCustNo());
        assertEquals(1, summary.getMatchedByMpn());
        assertEquals(1, summary.getMatchedByDesc());
    }

    @Test
    void computeDescHash_deterministic() {
        String h1 = Level0HistoryMatcher.computeDescHash("10K 0402", "0402");
        String h2 = Level0HistoryMatcher.computeDescHash("10K 0402", "0402");
        assertEquals(h1, h2);
    }

    @Test
    void computeDescHash_caseInsensitive() {
        String h1 = Level0HistoryMatcher.computeDescHash("RC0402FR", "0402");
        String h2 = Level0HistoryMatcher.computeDescHash("rc0402fr", "0402");
        assertEquals(h1, h2);
    }

    // ==================== 辅助方法 ====================

    private BomMatchResultDO grayResult(Long id, String custMaterialNo, String mpnA,
            String description, String wrapper) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setId(id);
        r.setTenantId("T1");
        r.setJobId(100L);
        r.setExtRowId("ext-" + id);
        r.setMatchStatus(0);
        r.setRiskLevel("GRAY");
        r.setCustMaterialNo(custMaterialNo);
        r.setMpnA(mpnA);
        r.setDescription(description);
        r.setWrapper(wrapper);
        return r;
    }

    private BomMatchHistoryDO historyRecord(String materialCode, String decision) {
        BomMatchHistoryDO h = new BomMatchHistoryDO();
        h.setId(System.nanoTime());
        h.setMaterialCode(materialCode);
        h.setDecision(decision);
        h.setIsValid(true);
        h.setConfirmedAt(LocalDateTime.now());
        return h;
    }

    private String extractReasonCode(BomMatchResultDO result) {
        String codes = result.getReasonCodes();
        if (codes == null) return null;
        return codes.replaceAll("[\\[\\]\"]", "");
    }
}
