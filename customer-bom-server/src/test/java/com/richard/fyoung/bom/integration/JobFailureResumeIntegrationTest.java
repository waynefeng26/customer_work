package com.richard.fyoung.bom.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.dto.JobDetailResponse;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.enums.ErrorKind;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.service.JobFailureService;
import com.richard.fyoung.bom.service.JobQueryService;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 失败后从原步骤续跑：在 H2 上验证 fail → enter(续跑) → retry 的真实 SQL（含租户拦截、条件更新）。
 */
@SpringBootTest
@ActiveProfiles("test")
class JobFailureResumeIntegrationTest {

    @Autowired private BomJobMapper jobMapper;
    @Autowired private JobFailureService failureService;
    @Autowired private JobQueryService jobQueryService;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void setTenant() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private BomJobDO newJob(String status) {
        BomJobDO job = new BomJobDO();
        job.setJobUuid(UUID.randomUUID().toString());
        job.setTenantId("test-tenant");
        job.setOwnerId("tester");
        job.setCustomerCode("CUST001");
        job.setBomType("OEM");
        job.setSourceFileId(1L);
        job.setColumnMapping("{\"客户物料编码\":\"cust_material_no\"}");
        job.setOptions("{}");
        job.setStatus(status);
        job.setProgress("{}");
        job.setStats("{}");
        job.setExtResultSynced(false);
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.insert(job);
        return job;
    }

    @Test
    void matchFailure_recordsStep_andSameToolResumesWithoutNewJob() throws Exception {
        BomJobDO job = newJob("MATCHING_DET");
        job.setExtJobId("remote-1");
        jobMapper.updateById(job);

        String json = failureService.fail(job, "MATCHING_DET", ErrorKind.RETRYABLE, "确定性匹配失败: 401", false);

        JsonNode node = objectMapper.readTree(json);
        assertFalse(node.get("success").asBoolean());
        assertEquals("RETRYABLE", node.get("errorKind").asText());
        assertEquals("MATCHING_DET", node.get("failedStep").asText());
        assertTrue(node.get("retryable").asBoolean());
        assertTrue(node.get("nextAction").asText().contains(BomToolNames.RUN_DETERMINISTIC_MATCH));

        BomJobDO failed = jobMapper.selectById(job.getId());
        assertEquals("FAILED", failed.getStatus());
        assertEquals("MATCHING_DET", failed.getFailedStep());
        assertEquals("RETRYABLE", failed.getErrorKind());
        assertEquals("remote-1", failed.getExtJobId(), "未要求清除时必须保留 extJobId");

        // 同一工具再次调用：放行，并把任务恢复到入口状态
        assertNull(failureService.enter(failed, BomToolNames.RUN_DETERMINISTIC_MATCH));
        assertEquals("MAPPING", failed.getStatus());

        BomJobDO resumed = jobMapper.selectById(job.getId());
        assertEquals("MAPPING", resumed.getStatus());
        assertNull(resumed.getFailedStep());
        assertNull(resumed.getErrorKind());
        assertNull(resumed.getErrorMessage());
        assertEquals(1, resumed.getRetryCount());
        assertEquals("remote-1", resumed.getExtJobId());
    }

    @Test
    void fail_withClearExtJobId_nullsRemoteId() {
        BomJobDO job = newJob("MATCHING_DET");
        job.setExtJobId("remote-2");
        jobMapper.updateById(job);

        failureService.fail(job, "MATCHING_DET", ErrorKind.NEEDS_FIX, "远端失败", true);

        assertNull(jobMapper.selectById(job.getId()).getExtJobId());
    }

    @Test
    void wrongTool_isRejected_andStateUntouched() {
        BomJobDO job = newJob("MATCHING_DET");
        failureService.fail(job, "MATCHING_DET", ErrorKind.RETRYABLE, "x", false);
        BomJobDO failed = jobMapper.selectById(job.getId());

        String err = failureService.enter(failed, BomToolNames.GENERATE_REVIEW_WORKBOOK);
        assertNotNull(err);
        assertTrue(err.contains(BomToolNames.RUN_DETERMINISTIC_MATCH), err);
        assertEquals("FAILED", jobMapper.selectById(job.getId()).getStatus());
    }

    @Test
    void concurrentResume_onlyOneWins() {
        BomJobDO job = newJob("MATCHING_DET");
        failureService.fail(job, "MATCHING_DET", ErrorKind.RETRYABLE, "x", false);

        // 两个调用方各自拿到同一份 FAILED 快照
        BomJobDO a = jobMapper.selectById(job.getId());
        BomJobDO b = jobMapper.selectById(job.getId());

        assertNull(failureService.enter(a, BomToolNames.RUN_DETERMINISTIC_MATCH));
        String second = failureService.enter(b, BomToolNames.RUN_DETERMINISTIC_MATCH);
        assertNotNull(second, "第二个调用方必须被条件更新挡住，不能重复续跑");
        assertEquals(1, jobMapper.selectById(job.getId()).getRetryCount());
    }

    @Test
    void cancelledJob_isNotOverwrittenByFailure() {
        BomJobDO job = newJob("CANCELLED");
        failureService.fail(job, "MATCHING_DET", ErrorKind.RETRYABLE, "x", false);
        assertEquals("CANCELLED", jobMapper.selectById(job.getId()).getStatus());
    }

    @Test
    void restRetry_resumesToFailedStepEntry_notCreated() {
        BomJobDO job = newJob("MATCHING_DET");
        failureService.fail(job, "MATCHING_DET", ErrorKind.RETRYABLE, "x", false);

        JobDetailResponse before = jobQueryService.getJob(job.getJobUuid());
        assertEquals("FAILED", before.getStatus());
        assertEquals("MATCHING_DET", before.getFailedStep());
        assertTrue(before.isRetryable());

        jobQueryService.retryJob(job.getJobUuid());

        BomJobDO after = jobMapper.selectById(job.getId());
        assertEquals("MAPPING", after.getStatus(), "重试应回到失败步骤的入口状态，而不是 CREATED");
        assertEquals(1, after.getRetryCount());
    }

    @Test
    void restRetry_legacyFailedJobWithoutStep_fallsBackToCreated() {
        BomJobDO job = newJob("FAILED");
        job.setErrorMessage("old failure");
        jobMapper.updateById(job);

        jobQueryService.retryJob(job.getJobUuid());

        assertEquals("CREATED", jobMapper.selectById(job.getId()).getStatus());
    }

    @Test
    void restRetry_fatalOrOverLimit_isRejectedWithReason() {
        BomJobDO fatal = newJob("PARSING");
        failureService.fail(fatal, "PARSING", ErrorKind.FATAL, "源文件记录不存在", false);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> jobQueryService.retryJob(fatal.getJobUuid()));
        assertTrue(ex.getMessage().contains("不可续跑"), ex.getMessage());
        assertFalse(jobQueryService.getJob(fatal.getJobUuid()).isRetryable());

        BomJobDO tired = newJob("MATCHING_DET");
        failureService.fail(tired, "MATCHING_DET", ErrorKind.RETRYABLE, "x", false);
        tired = jobMapper.selectById(tired.getId());
        tired.setRetryCount(10);
        jobMapper.updateById(tired);
        String jobUuid = tired.getJobUuid();
        assertThrows(IllegalStateException.class, () -> jobQueryService.retryJob(jobUuid));
    }

    @Test
    void restRetry_nonFailedJob_isRejected() {
        BomJobDO job = newJob("MAPPING");
        assertThrows(IllegalStateException.class, () -> jobQueryService.retryJob(job.getJobUuid()));
    }
}
