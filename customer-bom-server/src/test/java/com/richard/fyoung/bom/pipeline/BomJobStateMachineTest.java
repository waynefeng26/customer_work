package com.richard.fyoung.bom.pipeline;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class BomJobStateMachineTest {

    private final BomJobStateMachine sm = new BomJobStateMachine(null, null);

    @ParameterizedTest
    @CsvSource({
        "CREATED, PARSING, true",
        "CREATED, CANCELLED, true",
        "CREATED, MATCHING_DET, false",
        "PARSING, MAPPING, true",
        "PARSING, FAILED, true",
        "PARSING, ASSEMBLING, false",
        "MAPPING, MAPPING_PENDING, true",
        "MAPPING, FAILED, true",
        "MAPPING_PENDING, MATCHING_DET, true",
        "MAPPING_PENDING, CANCELLED, true",
        "MATCHING_DET, ASSEMBLING, true",
        "MATCHING_DET, MATCHING_PARAM, true",
        "MATCHING_DET, FAILED, true",
        "ASSEMBLING, HISTORY_DET, true",
        "ASSEMBLING, FAILED, true",
        "HISTORY_DET, CROSS_CHECK, true",
        "HISTORY_DET, FAILED, true",
        "CROSS_CHECK, RISK_GRADING, true",
        "CROSS_CHECK, FAILED, true",
        "RISK_GRADING, REVIEW_READY, true",
        "RISK_GRADING, FAILED, true",
        "REVIEW_READY, REVIEW_PROCESSING, true",
        "REVIEW_READY, CANCELLED, true",
        "REVIEW_READY, COMPLETED, false",
        "REVIEW_PROCESSING, COMPLETED, true",
        "REVIEW_PROCESSING, FAILED, true",
        "COMPLETED, REVIEW_PROCESSING, true",
        "FAILED, PARSING, true",
        "FAILED, MATCHING_DET, true",
        "FAILED, ASSEMBLING, true"
    })
    void canTransition_validation(String from, String to, boolean expected) {
        assertEquals(expected, sm.canTransition(from, to),
            String.format("%s → %s should be %s", from, to, expected));
    }

    @Test
    void p1_mvp_happy_path_all_transitions_legal() {
        String[] path = {"CREATED", "PARSING", "MAPPING", "MAPPING_PENDING",
                         "MATCHING_DET", "ASSEMBLING", "HISTORY_DET",
                         "CROSS_CHECK", "RISK_GRADING", "REVIEW_READY"};
        for (int i = 0; i < path.length - 1; i++) {
            assertTrue(sm.canTransition(path[i], path[i + 1]),
                String.format("P1 MVP path: %s → %s should be legal", path[i], path[i + 1]));
        }
    }

    @Test
    void full_path_with_param_matching_legal() {
        String[] path = {"CREATED", "PARSING", "MAPPING", "MAPPING_PENDING",
                         "MATCHING_DET", "MATCHING_PARAM", "ADJUDICATING",
                         "ASSEMBLING", "HISTORY_DET", "CROSS_CHECK",
                         "RISK_GRADING", "REVIEW_READY",
                         "REVIEW_PROCESSING", "COMPLETED"};
        for (int i = 0; i < path.length - 1; i++) {
            assertTrue(sm.canTransition(path[i], path[i + 1]),
                String.format("Full path: %s → %s should be legal", path[i], path[i + 1]));
        }
    }

    @Test
    void failed_can_retry_to_worker_steps() {
        for (String step : new String[]{"PARSING", "MAPPING", "MATCHING_DET", "ASSEMBLING"}) {
            assertTrue(sm.canTransition("FAILED", step),
                String.format("FAILED → %s should be legal for retry", step));
        }
    }

    @Test
    void unknown_status_returns_false() {
        assertFalse(sm.canTransition("NONEXISTENT", "PARSING"));
    }

    @Test
    void isWorkerStep_checks() {
        assertTrue(sm.isWorkerStep("PARSING"));
        assertTrue(sm.isWorkerStep("MAPPING"));
        assertTrue(sm.isWorkerStep("MATCHING_DET"));
        assertTrue(sm.isWorkerStep("MATCHING_PARAM"));
        assertTrue(sm.isWorkerStep("ASSEMBLING"));
        assertTrue(sm.isWorkerStep("HISTORY_DET"));
        assertTrue(sm.isWorkerStep("CROSS_CHECK"));
        assertTrue(sm.isWorkerStep("RISK_GRADING"));
        assertFalse(sm.isWorkerStep("MAPPING_PENDING"));
        assertFalse(sm.isWorkerStep("REVIEW_READY"));
        assertFalse(sm.isWorkerStep("CREATED"));
    }

    @Test
    void getStepHandler_returns_null_for_non_worker_steps() {
        assertNull(sm.getStepHandler("MAPPING_PENDING"));
        assertNull(sm.getStepHandler("REVIEW_READY"));
        assertNull(sm.getStepHandler("CREATED"));
    }
}
