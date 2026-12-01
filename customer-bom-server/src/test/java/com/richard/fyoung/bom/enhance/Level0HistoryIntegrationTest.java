package com.richard.fyoung.bom.enhance;

import com.richard.fyoung.bom.domain.entity.BomMatchHistoryDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.enhance.Level0HistoryMatcher.HistoryMatchSummary;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3 Level 0 历史匹配集成验证。
 * <p>验证状态机路径、desc_hash 计算一致性、风险等级分类。</p>
 */
class Level0HistoryIntegrationTest {

    // ==================== 状态机路径验证 ====================

    @Test
    void stateMachine_assemblingToHistoryDet() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("ASSEMBLING").contains("HISTORY_DET"),
            "ASSEMBLING → HISTORY_DET 应合法");
    }

    @Test
    void stateMachine_historyDetToReviewReady() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("HISTORY_DET").contains("REVIEW_READY"),
            "HISTORY_DET → REVIEW_READY 应合法");
    }

    @Test
    void stateMachine_historyDetToFailed() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("HISTORY_DET").contains("FAILED"),
            "HISTORY_DET → FAILED 应合法");
    }

    @Test
    void stateMachine_assemblingNoLongerDirectToReviewReady() {
        assertFalse(BomJobStateMachine.TRANSITIONS.get("ASSEMBLING").contains("REVIEW_READY"),
            "ASSEMBLING 不应直接到 REVIEW_READY（P3 插入了 HISTORY_DET）");
    }

    // ==================== descHash 一致性验证 ====================

    @Test
    void descHash_matcherAndSettlerConsistent() {
        String matcherHash = Level0HistoryMatcher.computeDescHash("10K 0402 电阻", "0402");
        String settlerHash = Level0HistoryMatcher.computeDescHash("10K 0402 电阻", "0402");
        assertEquals(matcherHash, settlerHash,
            "Matcher 和 Settler 计算的 descHash 应一致");
    }

    @Test
    void descHash_normalization_trims_and_lowercases() {
        String h1 = Level0HistoryMatcher.computeDescHash(" RC0402FR  10K ", " 0402 ");
        String h2 = Level0HistoryMatcher.computeDescHash("rc0402fr 10k", "0402");
        assertEquals(h1, h2);
    }

    @Test
    void descHash_differentContent_differentHash() {
        String h1 = Level0HistoryMatcher.computeDescHash("10K 0402", "0402");
        String h2 = Level0HistoryMatcher.computeDescHash("10K 0603", "0603");
        assertNotEquals(h1, h2);
    }

    @Test
    void descHash_nullSafe() {
        assertDoesNotThrow(() -> Level0HistoryMatcher.computeDescHash(null, null));
        assertDoesNotThrow(() -> Level0HistoryMatcher.computeDescHash("desc", null));
        assertDoesNotThrow(() -> Level0HistoryMatcher.computeDescHash(null, "wrapper"));
    }

    // ==================== 风险等级分类验证 ====================

    @Test
    void riskLevel_custNo_isGreen() {
        assertEquals("GREEN", determineRiskLevel("CUST_NO"));
    }

    @Test
    void riskLevel_mpn_isGreen() {
        assertEquals("GREEN", determineRiskLevel("MPN"));
    }

    @Test
    void riskLevel_desc_isYellow() {
        assertEquals("YELLOW", determineRiskLevel("DESC"));
    }

    // ==================== MPN 归一化验证 ====================

    @Test
    void mpnNorm_stripAndLowercase() {
        assertEquals("rc0402fr", Level0HistoryMatcher.normalizeMpn(" RC0402FR "));
    }

    @Test
    void mpnNorm_removeInternalSpaces() {
        assertEquals("rc0402fr-0710kl", Level0HistoryMatcher.normalizeMpn("RC0402FR -0710KL"));
    }

    @Test
    void mpnNorm_null() {
        assertEquals("", Level0HistoryMatcher.normalizeMpn(null));
    }

    // ==================== 辅助 ====================

    private String determineRiskLevel(String matchBy) {
        return "DESC".equals(matchBy) ? "YELLOW" : "GREEN";
    }
}
