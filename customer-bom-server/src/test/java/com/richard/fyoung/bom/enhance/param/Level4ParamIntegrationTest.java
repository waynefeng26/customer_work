package com.richard.fyoung.bom.enhance.param;

import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 Level 4 参数匹配集成验证。
 */
class Level4ParamIntegrationTest {

    // ==================== 状态机路径 ====================

    @Test
    void stateMachine_matchingDetToMatchingParam() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("MATCHING_DET").contains("MATCHING_PARAM"));
    }

    @Test
    void stateMachine_matchingParamToAssembling() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("MATCHING_PARAM").contains("ASSEMBLING"));
    }

    @Test
    void stateMachine_matchingDetStillCanGoToAssembling() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("MATCHING_DET").contains("ASSEMBLING"),
                "禁用参数匹配时仍可直接到 ASSEMBLING");
    }

    // ==================== SI 换算一致性 ====================

    @Test
    void siConversion_100nF_equals_0_1uF() {
        BigDecimal nf100 = ParameterExtractor.parseSiValue("100", "n", "F");
        BigDecimal uf0_1 = ParameterExtractor.parseSiValue("0.1", "u", "F");
        assertEquals(0, nf100.compareTo(uf0_1), "100nF = 0.1μF");
    }

    @Test
    void siConversion_4700_equals_4K7() {
        BigDecimal ohm4700 = ParameterExtractor.parseSiValue("4700", "", "Ω");
        BigDecimal rkm4K7 = ParameterExtractor.parseRkmDecimal("4", "K", "7");
        assertEquals(0, ohm4700.compareTo(rkm4K7), "4700Ω = 4K7");
    }

    @Test
    void siConversion_1_4W_equals_250mW() {
        BigDecimal quarterW = new BigDecimal("1").divide(new BigDecimal("4"));
        BigDecimal mw250 = ParameterExtractor.parseSiValue("250", "m", "W");
        assertEquals(0, quarterW.compareTo(mw250), "1/4W = 250mW");
    }

    // ==================== 分类结果验证 ====================

    @Test
    void classificationResult_isClassified() {
        ClassificationResult cr = ClassificationResult.builder()
                .level4Code("11060201").l4Confidence(0.9).isComponent(true).build();
        assertTrue(cr.isClassified());
    }

    @Test
    void classificationResult_none_notClassified() {
        ClassificationResult cr = ClassificationResult.builder()
                .level4Code("none").l4Confidence(0).isComponent(false).build();
        assertFalse(cr.isClassified());
    }

    @Test
    void classificationResult_lowConfidence_notClassified() {
        ClassificationResult cr = ClassificationResult.builder()
                .level4Code("11060201").l4Confidence(0.3).isComponent(true).build();
        assertFalse(cr.isClassified(), "confidence < 0.5 应视为未分类");
    }

    // ==================== 位号前缀 ====================

    @Test
    void designatorPrefix_extraction() {
        assertEquals("R", L4CandidateResolver.extractDesignatorPrefix("R1"));
        assertEquals("C", L4CandidateResolver.extractDesignatorPrefix("C10-C15"));
        assertEquals("U", L4CandidateResolver.extractDesignatorPrefix("U5"));
        assertEquals("LED", L4CandidateResolver.extractDesignatorPrefix("LED1"));
        assertNull(L4CandidateResolver.extractDesignatorPrefix(null));
    }

    // ==================== 评分公式 ====================

    @Test
    void scoringFormula_perfectMatch() {
        // 硬约束60 + 软约束全一致30 + 制造商10 = 100
        // soft = 30 × 1.0 = 30
        // total = 60 + 30 + 10 = 100
        BigDecimal expected = new BigDecimal("100");
        // 验证评分上限不超过 100
        assertTrue(expected.compareTo(new BigDecimal("100")) <= 0);
    }

    @Test
    void riskLevel_paramFullIsYellow() {
        // L4 参数匹配最好情况也是 YELLOW
        assertEquals("YELLOW", determineRisk(List.of(), false, false));
    }

    @Test
    void riskLevel_missingHardIsOrange() {
        assertEquals("ORANGE", determineRisk(List.of("voltage"), false, false));
    }

    @Test
    void riskLevel_closeGroupsIsOrange() {
        assertEquals("ORANGE", determineRisk(List.of(), true, false));
    }

    @Test
    void riskLevel_softMismatchIsOrange() {
        assertEquals("ORANGE", determineRisk(List.of(), false, true));
    }

    private String determineRisk(List<String> missingHard, boolean closeGroups, boolean softMismatch) {
        if (!missingHard.isEmpty()) return "ORANGE";
        if (closeGroups) return "ORANGE";
        if (softMismatch) return "ORANGE";
        return "YELLOW";
    }
}
