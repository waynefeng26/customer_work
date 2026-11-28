package com.richard.fyoung.bom.domain.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobStatusTest {

    @Test
    void workerSteps_shouldBeCorrect() {
        assertTrue(JobStatus.PARSING.isWorkerStep());
        assertTrue(JobStatus.MATCHING_DET.isWorkerStep());
        assertFalse(JobStatus.CREATED.isWorkerStep());
        assertFalse(JobStatus.MAPPING_PENDING.isWorkerStep());
        assertFalse(JobStatus.REVIEW_READY.isWorkerStep());
    }

    @Test
    void terminalStates_shouldBeCorrect() {
        assertTrue(JobStatus.COMPLETED.isTerminal());
        assertTrue(JobStatus.FAILED.isTerminal());
        assertTrue(JobStatus.CANCELLED.isTerminal());
        assertFalse(JobStatus.CREATED.isTerminal());
        assertFalse(JobStatus.MATCHING_DET.isTerminal());
    }

    @Test
    void riskLevel_worse_shouldPickMoreSevere() {
        assertEquals(RiskLevel.RED, RiskLevel.GREEN.worse(RiskLevel.RED));
        assertEquals(RiskLevel.RED, RiskLevel.RED.worse(RiskLevel.YELLOW));
    }

    @Test
    void taskType_shouldContainExtPoll() {
        assertEquals(TaskType.EXT_POLL, TaskType.valueOf("EXT_POLL"));
    }
}
