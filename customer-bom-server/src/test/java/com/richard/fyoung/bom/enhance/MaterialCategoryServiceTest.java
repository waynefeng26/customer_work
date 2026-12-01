package com.richard.fyoung.bom.enhance;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomMaterialCategoryDO;
import com.richard.fyoung.bom.mapper.BomMaterialCategoryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MaterialCategoryServiceTest {

    private BomMaterialCategoryMapper mapper;
    private BomProperties bomProperties;
    private MaterialCategoryService service;

    @BeforeEach
    void setUp() {
        mapper = mock(BomMaterialCategoryMapper.class);
        bomProperties = new BomProperties();

        List<BomMaterialCategoryDO> mockData = List.of(
                buildCategory("1101A1", "11", "电阻", "1101", "固定电阻", "11010A", "贴片电阻", "SMD电阻-片式固定电阻器"),
                buildCategory("1101A2", "11", "电阻", "1101", "固定电阻", "11010A", "贴片电阻", "排阻"),
                buildCategory("1201B1", "12", "电容", "1201", "固定电容", "12010B", "MLCC", "MLCC片式多层陶瓷电容器"),
                buildCategory("3001C1", "30", "客供料", "3001", "客供", "30010C", "客供", "客供件"),
                buildCategory("3401D1", "34", "HET-软件", "3401", "软件", "34010D", "软件", "嵌入式软件")
        );
        when(mapper.selectList(any())).thenReturn(mockData);

        service = new MaterialCategoryService(mapper, bomProperties);
    }

    @Test
    void getLevel1Options_filtersExcluded() {
        Map<String, String> options = service.getLevel1Options();

        assertTrue(options.containsKey("11"));
        assertTrue(options.containsKey("12"));
        assertFalse(options.containsKey("30"));
        assertFalse(options.containsKey("34"));
    }

    @Test
    void getLevel4ByLevel1_returnsCandidates() {
        Map<String, String> l4s = service.getLevel4ByLevel1("11");

        assertEquals(2, l4s.size());
        assertEquals("SMD电阻-片式固定电阻器", l4s.get("1101A1"));
        assertEquals("排阻", l4s.get("1101A2"));
    }

    @Test
    void getLevel4ByLevel1_unknownL1_returnsEmpty() {
        assertTrue(service.getLevel4ByLevel1("99").isEmpty());
    }

    @Test
    void isInScope_scopedCode_true() {
        assertTrue(service.isInScope("11"));
        assertTrue(service.isInScope("12"));
    }

    @Test
    void isInScope_excludedCode_false() {
        assertFalse(service.isInScope("30"));
        assertFalse(service.isInScope("34"));
    }

    @Test
    void isInScope_null_false() {
        assertFalse(service.isInScope(null));
    }

    private static BomMaterialCategoryDO buildCategory(
            String l4Code, String l1Code, String l1Name,
            String l2Code, String l2Name,
            String l3Code, String l3Name, String l4Name) {
        BomMaterialCategoryDO cat = new BomMaterialCategoryDO();
        cat.setLevel4Code(l4Code);
        cat.setLevel1Code(l1Code);
        cat.setLevel1Name(l1Name);
        cat.setLevel2Code(l2Code);
        cat.setLevel2Name(l2Name);
        cat.setLevel3Code(l3Code);
        cat.setLevel3Name(l3Name);
        cat.setLevel4Name(l4Name);
        return cat;
    }
}
