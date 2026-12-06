package com.richard.fyoung.bom.agent.tools;

import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
}
