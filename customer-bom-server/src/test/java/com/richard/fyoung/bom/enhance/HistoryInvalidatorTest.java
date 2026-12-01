package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.richard.fyoung.bom.domain.entity.BomMatchHistoryDO;
import com.richard.fyoung.bom.mapper.BomMatchHistoryMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class HistoryInvalidatorTest {

    private BomMatchHistoryMapper historyMapper;
    private HistoryInvalidator invalidator;

    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            BomMatchHistoryDO.class);
    }

    @BeforeEach
    void setUp() {
        historyMapper = mock(BomMatchHistoryMapper.class);
        invalidator = new HistoryInvalidator(historyMapper);
    }

    @Test
    void invalidateSingle() {
        BomMatchHistoryDO h = new BomMatchHistoryDO();
        h.setId(1L);
        h.setIsValid(true);
        when(historyMapper.selectById(1L)).thenReturn(h);
        when(historyMapper.updateById(any(BomMatchHistoryDO.class))).thenReturn(1);

        invalidator.invalidate(1L, "MATERIAL_STATUS");

        ArgumentCaptor<BomMatchHistoryDO> captor = ArgumentCaptor.forClass(BomMatchHistoryDO.class);
        verify(historyMapper).updateById(captor.capture());
        assertFalse(captor.getValue().getIsValid());
        assertEquals("MATERIAL_STATUS", captor.getValue().getInvalidReason());
    }

    @Test
    void batchInvalidate() {
        when(historyMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(5);

        int affected = invalidator.invalidateByMaterialCodes(
            List.of("HET-001", "HET-002", "HET-003"), "DISCONT");

        assertEquals(5, affected);
        verify(historyMapper).update(isNull(), any(LambdaUpdateWrapper.class));
    }

    @Test
    void alreadyInvalid_noOp() {
        BomMatchHistoryDO h = new BomMatchHistoryDO();
        h.setId(2L);
        h.setIsValid(false);
        when(historyMapper.selectById(2L)).thenReturn(h);

        invalidator.invalidate(2L, "SHOULD_NOT_UPDATE");

        verify(historyMapper, never()).updateById(any(BomMatchHistoryDO.class));
    }

    @Test
    void emptyList_returnsZero() {
        int affected = invalidator.invalidateByMaterialCodes(List.of(), "REASON");
        assertEquals(0, affected);
        verifyNoInteractions(historyMapper);
    }

    @Test
    void nullList_returnsZero() {
        int affected = invalidator.invalidateByMaterialCodes(null, "REASON");
        assertEquals(0, affected);
        verifyNoInteractions(historyMapper);
    }
}
