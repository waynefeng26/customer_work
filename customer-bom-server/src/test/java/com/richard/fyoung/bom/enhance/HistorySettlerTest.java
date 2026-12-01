package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.*;
import com.richard.fyoung.bom.mapper.BomMatchHistoryMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HistorySettlerTest {

    private BomMatchHistoryMapper historyMapper;
    private BomMatchResultMapper resultMapper;
    private HistorySettler settler;

    @BeforeEach
    void setUp() {
        historyMapper = mock(BomMatchHistoryMapper.class);
        resultMapper = mock(BomMatchResultMapper.class);
        MpnNormEnhancer mpnNormEnhancer = mock(MpnNormEnhancer.class);
        when(mpnNormEnhancer.normalizeMpn(any())).thenAnswer(inv -> {
            String mpn = inv.getArgument(0);
            return mpn == null ? "" : mpn.strip().toUpperCase().replaceAll("\\s+", "");
        });
        settler = new HistorySettler(historyMapper, resultMapper, mpnNormEnhancer);
        when(historyMapper.delete(any(LambdaQueryWrapper.class))).thenReturn(0);
        when(historyMapper.insert(any(BomMatchHistoryDO.class))).thenReturn(1);
    }

    @Test
    void confirmDecision_settles() {
        BomMatchResultDO result = resultWith("MAT-001", "MPN-001", "HET-100", "描述", "0402");
        when(resultMapper.selectById(1L)).thenReturn(result);

        int settled = settler.settle(job(), review(), List.of(reviewLine(1L, "CONFIRM", null)));

        assertEquals(1, settled);
        ArgumentCaptor<BomMatchHistoryDO> captor = ArgumentCaptor.forClass(BomMatchHistoryDO.class);
        verify(historyMapper).insert(captor.capture());
        assertEquals("CONFIRM", captor.getValue().getDecision());
        assertEquals("HET-100", captor.getValue().getMaterialCode());
        assertNotNull(captor.getValue().getDescHash());
    }

    @Test
    void pickDecision_settles() {
        BomMatchResultDO result = resultWith("MAT-002", null, "HET-200", null, null);
        when(resultMapper.selectById(2L)).thenReturn(result);

        int settled = settler.settle(job(), review(),
            List.of(reviewLine(2L, "PICK_2", "HET-ALT-201")));

        assertEquals(1, settled);
        ArgumentCaptor<BomMatchHistoryDO> captor = ArgumentCaptor.forClass(BomMatchHistoryDO.class);
        verify(historyMapper).insert(captor.capture());
        assertEquals("PICK", captor.getValue().getDecision());
        assertEquals("HET-ALT-201", captor.getValue().getMaterialCode());
    }

    @Test
    void specifyDecision_settles() {
        BomMatchResultDO result = resultWith("MAT-003", null, null, null, null);
        when(resultMapper.selectById(3L)).thenReturn(result);

        int settled = settler.settle(job(), review(),
            List.of(reviewLine(3L, "SPECIFY", "HET-NEW-301")));

        assertEquals(1, settled);
        ArgumentCaptor<BomMatchHistoryDO> captor = ArgumentCaptor.forClass(BomMatchHistoryDO.class);
        verify(historyMapper).insert(captor.capture());
        assertEquals("SPECIFY", captor.getValue().getDecision());
        assertEquals("HET-NEW-301", captor.getValue().getMaterialCode());
    }

    @Test
    void rejectDecision_notSettled() {
        int settled = settler.settle(job(), review(), List.of(reviewLine(1L, "REJECT", null)));

        assertEquals(0, settled);
        verify(historyMapper, never()).insert(any(BomMatchHistoryDO.class));
    }

    @Test
    void noneDecision_notSettled() {
        int settled = settler.settle(job(), review(), List.of(reviewLine(1L, "NONE", null)));

        assertEquals(0, settled);
        verify(historyMapper, never()).insert(any(BomMatchHistoryDO.class));
    }

    @Test
    void idempotent_sameJobResult() {
        BomMatchResultDO result = resultWith("MAT-001", null, "HET-100", null, null);
        when(resultMapper.selectById(1L)).thenReturn(result);

        settler.settle(job(), review(), List.of(reviewLine(1L, "CONFIRM", null)));
        settler.settle(job(), review(), List.of(reviewLine(1L, "CONFIRM", null)));

        // 每次 settle 前先 delete，所以不会重复
        verify(historyMapper, times(2)).delete(any(LambdaQueryWrapper.class));
        verify(historyMapper, times(2)).insert(any(BomMatchHistoryDO.class));
    }

    // ==================== 辅助方法 ====================

    private BomJobDO job() {
        BomJobDO job = new BomJobDO();
        job.setId(100L);
        job.setJobUuid("job-001");
        job.setTenantId("T1");
        job.setCustomerCode("CUST-A");
        return job;
    }

    private BomReviewDO review() {
        BomReviewDO review = new BomReviewDO();
        review.setId(200L);
        review.setReviewerId("reviewer-001");
        return review;
    }

    private BomReviewLineDO reviewLine(Long resultId, String decision, String specifiedCode) {
        BomReviewLineDO line = new BomReviewLineDO();
        line.setResultId(resultId);
        line.setDecision(decision);
        line.setSpecifiedCode(specifiedCode);
        return line;
    }

    private BomMatchResultDO resultWith(String custMaterialNo, String mpnA,
            String materialCode, String description, String wrapper) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setId(1L);
        r.setCustMaterialNo(custMaterialNo);
        r.setMpnA(mpnA);
        r.setMaterialCode(materialCode);
        r.setDescription(description);
        r.setWrapper(wrapper);
        r.setSource("MAPPING");
        return r;
    }
}
