package com.richard.fyoung.bom.enhance.param;

import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class L4CandidateResolverTest {

    private MaterialCategoryService categoryService;
    private L4CandidateResolver resolver;

    @BeforeEach
    void setUp() {
        categoryService = mock(MaterialCategoryService.class);
        resolver = new L4CandidateResolver(categoryService);
    }

    // ── extractDesignatorPrefix（保留原有 7 个用例） ──

    @Test
    void extractDesignatorPrefix_R1() {
        assertEquals("R", L4CandidateResolver.extractDesignatorPrefix("R1"));
    }

    @Test
    void extractDesignatorPrefix_C10() {
        assertEquals("C", L4CandidateResolver.extractDesignatorPrefix("C10"));
    }

    @Test
    void extractDesignatorPrefix_LED3() {
        assertEquals("LED", L4CandidateResolver.extractDesignatorPrefix("LED3"));
    }

    @Test
    void extractDesignatorPrefix_U5() {
        assertEquals("U", L4CandidateResolver.extractDesignatorPrefix("U5"));
    }

    @Test
    void extractDesignatorPrefix_null() {
        assertNull(L4CandidateResolver.extractDesignatorPrefix(null));
    }

    @Test
    void extractDesignatorPrefix_empty() {
        assertNull(L4CandidateResolver.extractDesignatorPrefix(""));
    }

    @Test
    void extractDesignatorPrefix_numbersOnly() {
        assertNull(L4CandidateResolver.extractDesignatorPrefix("123"));
    }

    // ── resolveByLevel1 ──

    @Test
    void resolveByLevel1_happyPath() {
        when(categoryService.getLevel4ByLevel1("11")).thenReturn(Map.of(
                "1101A1", "SMD电阻", "1101A2", "排阻"));

        Map<String, String> result = resolver.resolveByLevel1("11");

        assertEquals(2, result.size());
        assertTrue(result.containsKey("1101A1"));
    }

    @Test
    void resolveByLevel1_emptyCode_returnsEmpty() {
        assertTrue(resolver.resolveByLevel1(null).isEmpty());
        assertTrue(resolver.resolveByLevel1("").isEmpty());
        assertTrue(resolver.resolveByLevel1("  ").isEmpty());
    }

    @Test
    void resolveByLevel1_noL4Found_returnsEmpty() {
        when(categoryService.getLevel4ByLevel1("99")).thenReturn(Map.of());
        assertTrue(resolver.resolveByLevel1("99").isEmpty());
    }

    @Test
    void resolveByLevel1_truncatesAt50() {
        Map<String, String> bigMap = new LinkedHashMap<>();
        for (int i = 0; i < 60; i++) {
            bigMap.put("L4_" + String.format("%03d", i), "category " + i);
        }
        when(categoryService.getLevel4ByLevel1("20")).thenReturn(bigMap);

        Map<String, String> result = resolver.resolveByLevel1("20");

        assertEquals(50, result.size());
    }
}
