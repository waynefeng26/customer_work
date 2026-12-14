package com.richard.fyoung.bom.agent.tools;

import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;

class ToolPreconditionsTest {

    @Test
    void nullJob_returnsError() {
        assertNotNull(ToolPreconditions.check(BomToolNames.PARSE_BOM_FILE, null));
    }

    @ParameterizedTest
    @CsvSource({
        "parse_bom_file,CREATED",
        "parse_bom_file,PARSING",
        "run_deterministic_match,MAPPING",
        "run_ai_enhancement,MATCHING_DET",
        "generate_review_workbook,MATCHING_DET",
        "generate_review_workbook,MATCHING_PARAM",
        "generate_review_workbook,ASSEMBLING",
    })
    void allowedStatus_passes(String toolName, String status) {
        BomJobDO job = new BomJobDO();
        job.setStatus(status);
        assertNull(ToolPreconditions.check(toolName, job),
            toolName + " should be allowed at status " + status);
    }

    @ParameterizedTest
    @CsvSource({
        "parse_bom_file,MAPPING",
        "parse_bom_file,MATCHING_DET",
        "run_deterministic_match,CREATED",
        "run_deterministic_match,MATCHING_DET",
        "run_ai_enhancement,CREATED",
        "run_ai_enhancement,MAPPING",
        "generate_review_workbook,CREATED",
        "generate_review_workbook,MAPPING",
    })
    void disallowedStatus_fails(String toolName, String status) {
        BomJobDO job = new BomJobDO();
        job.setStatus(status);
        assertNotNull(ToolPreconditions.check(toolName, job),
            toolName + " should be rejected at status " + status);
    }

    @Test
    void unknownTool_passes() {
        BomJobDO job = new BomJobDO();
        job.setStatus("WHATEVER");
        assertNull(ToolPreconditions.check("unknown_tool", job));
    }

    @Test
    void helperTools_haveNoPreconditions() {
        BomJobDO job = new BomJobDO();
        job.setStatus("CREATED");
        assertNull(ToolPreconditions.check(BomToolNames.CREATE_BOM_JOB, job));
        assertNull(ToolPreconditions.check(BomToolNames.GET_JOB_STATUS, job));
        assertNull(ToolPreconditions.check(BomToolNames.GET_JOB_RESULTS_SUMMARY, job));
    }

    // ===================== 失败续跑 / 中断续跑 =====================

    private static BomJobDO failedJob(String failedStep) {
        BomJobDO job = new BomJobDO();
        job.setStatus("FAILED");
        job.setFailedStep(failedStep);
        job.setErrorKind("RETRYABLE");
        job.setRetryCount(0);
        job.setSourceFileId(1L);
        job.setColumnMapping("{\"a\":\"b\"}");
        job.setExtResultSynced(true);
        return job;
    }

    @ParameterizedTest
    @CsvSource({
        "parse_bom_file,PARSING",
        "run_deterministic_match,MATCHING_DET",
        "run_ai_enhancement,MATCHING_PARAM",
        "generate_review_workbook,ASSEMBLING",
    })
    void failedAtOwnStep_canResume(String toolName, String failedStep) {
        assertNull(ToolPreconditions.check(toolName, failedJob(failedStep)),
            toolName + " should resume from FAILED(" + failedStep + ")");
    }

    @ParameterizedTest
    @CsvSource({
        "parse_bom_file,MATCHING_DET",
        "run_deterministic_match,PARSING",
        "run_deterministic_match,MATCHING_PARAM",
        "run_ai_enhancement,MATCHING_DET",
        "generate_review_workbook,PARSING",
    })
    void failedAtOtherStep_rejected_andPointsToRightTool(String toolName, String failedStep) {
        String err = ToolPreconditions.check(toolName, failedJob(failedStep));
        assertNotNull(err);
        assertTrue(err.contains(failedStep), err);
    }

    @Test
    void failed_withoutFailedStep_isLegacyAndRejected() {
        BomJobDO job = failedJob(null);
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, job));
    }

    @Test
    void failed_fatal_rejected() {
        BomJobDO job = failedJob("MATCHING_DET");
        job.setErrorKind("FATAL");
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, job));
    }

    @Test
    void failed_needsFix_stillResumable() {
        BomJobDO job = failedJob("MATCHING_DET");
        job.setErrorKind("NEEDS_FIX");
        assertNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, job));
    }

    @Test
    void failed_overRetryLimit_rejected() {
        BomJobDO job = failedJob("MATCHING_DET");
        job.setRetryCount(ToolPreconditions.MAX_RETRIES);
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, job));
    }

    @Test
    void failed_missingPrerequisites_rejected() {
        BomJobDO noMapping = failedJob("MATCHING_DET");
        noMapping.setColumnMapping(null);
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, noMapping));

        BomJobDO noMatchResult = failedJob("MATCHING_PARAM");
        noMatchResult.setExtResultSynced(false);
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_AI_ENHANCEMENT, noMatchResult));

        BomJobDO noSource = failedJob("PARSING");
        noSource.setSourceFileId(null);
        assertNotNull(ToolPreconditions.check(BomToolNames.PARSE_BOM_FILE, noSource));
    }

    @Test
    void matchingDet_notSynced_downstreamToolsRejected() {
        BomJobDO job = new BomJobDO();
        job.setStatus("MATCHING_DET");
        job.setExtResultSynced(false);
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_AI_ENHANCEMENT, job));
        assertNotNull(ToolPreconditions.check(BomToolNames.GENERATE_REVIEW_WORKBOOK, job));
    }

    @Test
    void matchingDet_inFlight_rejectsDuplicateMatch_butStaleIsResumable() {
        BomJobDO running = new BomJobDO();
        running.setStatus("MATCHING_DET");
        running.setExtResultSynced(false);
        running.setUpdatedAt(LocalDateTime.now().minusMinutes(1));
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, running, 10));

        BomJobDO stale = new BomJobDO();
        stale.setStatus("MATCHING_DET");
        stale.setExtResultSynced(false);
        stale.setUpdatedAt(LocalDateTime.now().minusMinutes(30));
        assertNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, stale, 10));
    }

    @Test
    void matchingDet_synced_matchToolStillRejected() {
        BomJobDO done = new BomJobDO();
        done.setStatus("MATCHING_DET");
        done.setExtResultSynced(true);
        done.setUpdatedAt(LocalDateTime.now().minusMinutes(60));
        assertNotNull(ToolPreconditions.check(BomToolNames.RUN_DETERMINISTIC_MATCH, done, 10));
    }
}