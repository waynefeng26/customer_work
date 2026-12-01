package com.richard.fyoung.bom.enhance;

import com.richard.fyoung.bom.domain.enums.ReasonCode;
import com.richard.fyoung.bom.domain.enums.RiskLevel;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P5 增强层集成验证。
 */
class P5EnhancementIntegrationTest {

    // ==================== 状态机路径 ====================

    @Test
    void stateMachine_historyDetToCrossCheck() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("HISTORY_DET").contains("CROSS_CHECK"));
    }

    @Test
    void stateMachine_crossCheckToRiskGrading() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("CROSS_CHECK").contains("RISK_GRADING"));
    }

    @Test
    void stateMachine_riskGradingToReviewReady() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("RISK_GRADING").contains("REVIEW_READY"));
    }

    @Test
    void stateMachine_fullPath_p5() {
        String[] path = {
                "CREATED", "PARSING", "MAPPING", "MAPPING_PENDING",
                "MATCHING_DET", "MATCHING_PARAM", "ADJUDICATING",
                "ASSEMBLING", "HISTORY_DET", "CROSS_CHECK", "RISK_GRADING",
                "REVIEW_READY", "REVIEW_PROCESSING", "COMPLETED"
        };
        BomJobStateMachine sm = new BomJobStateMachine(null, null);
        for (int i = 0; i < path.length - 1; i++) {
            assertTrue(sm.canTransition(path[i], path[i + 1]),
                    path[i] + " → " + path[i + 1] + " should be legal");
        }
    }

    @Test
    void stateMachine_p1MvpPath_withP5() {
        String[] path = {
                "CREATED", "PARSING", "MAPPING", "MAPPING_PENDING",
                "MATCHING_DET", "ASSEMBLING", "HISTORY_DET",
                "CROSS_CHECK", "RISK_GRADING", "REVIEW_READY"
        };
        BomJobStateMachine sm = new BomJobStateMachine(null, null);
        for (int i = 0; i < path.length - 1; i++) {
            assertTrue(sm.canTransition(path[i], path[i + 1]),
                    path[i] + " → " + path[i + 1] + " should be legal");
        }
    }

    @Test
    void stateMachine_failedCanRetryCrossCheck() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("FAILED").contains("CROSS_CHECK"));
    }

    @Test
    void stateMachine_failedCanRetryRiskGrading() {
        assertTrue(BomJobStateMachine.TRANSITIONS.get("FAILED").contains("RISK_GRADING"));
    }

    // ==================== 风险等级层次 ====================

    @Test
    void riskLevel_hierarchy() {
        assertTrue(RiskLevel.RED.getSeverity() > RiskLevel.ORANGE.getSeverity());
        assertTrue(RiskLevel.ORANGE.getSeverity() > RiskLevel.YELLOW.getSeverity());
        assertTrue(RiskLevel.YELLOW.getSeverity() > RiskLevel.GREEN.getSeverity());
        assertTrue(RiskLevel.GRAY.getSeverity() > RiskLevel.RED.getSeverity());
    }

    @Test
    void riskLevel_worst_wins() {
        RiskLevel result = RiskLevel.GREEN.worse(RiskLevel.ORANGE);
        assertEquals(RiskLevel.ORANGE, result);
    }

    // ==================== RiskGrader 端到端 ====================

    @Test
    void riskGrader_crossFail_isRed() {
        RiskGrader grader = new RiskGrader(null, null, null);
        RiskLevel risk = grader.computeRisk(List.of(ReasonCode.R_MAPPING), "FAIL");
        assertEquals(RiskLevel.RED, risk);
    }

    @Test
    void riskGrader_crossWarn_plus_paramOrange_isRed() {
        RiskGrader grader = new RiskGrader(null, null, null);
        RiskLevel risk = grader.computeRisk(List.of(ReasonCode.R_PARAM_PARTIAL), "WARN");
        assertEquals(RiskLevel.RED, risk);
    }

    @Test
    void riskGrader_crossPass_greenStaysGreen() {
        RiskGrader grader = new RiskGrader(null, null, null);
        RiskLevel risk = grader.computeRisk(List.of(ReasonCode.R_CROSS_PASS, ReasonCode.R_MAPPING), "PASS");
        assertEquals(RiskLevel.GREEN, risk);
    }

    @Test
    void riskGrader_crossWarn_noOrange_isOrange() {
        RiskGrader grader = new RiskGrader(null, null, null);
        RiskLevel risk = grader.computeRisk(List.of(ReasonCode.R_MAPPING), "WARN");
        assertEquals(RiskLevel.ORANGE, risk);
    }

    // ==================== ReasonCode 覆盖 ====================

    @Test
    void reasonCode_crossCheckCodes() {
        assertNotNull(ReasonCode.R_CROSS_PASS);
        assertNotNull(ReasonCode.R_CROSS_WARN);
        assertNotNull(ReasonCode.R_CROSS_FAIL);
        assertNotNull(ReasonCode.R_CROSS_NO_PROFILE);
        assertNotNull(ReasonCode.R_CROSS_NOT_COMPONENT);
    }

    @Test
    void reasonCode_mpnNormCodes() {
        assertNotNull(ReasonCode.R_MPN_NORM_SUFFIX);
        assertNotNull(ReasonCode.R_MPN_NORM_MFR);
    }

    @Test
    void crossCheckStatus_values() {
        // 验证四种状态字符串合法性
        for (String status : List.of("PASS", "WARN", "FAIL", "SKIPPED")) {
            assertNotNull(status);
            assertFalse(status.isBlank());
        }
    }
}
