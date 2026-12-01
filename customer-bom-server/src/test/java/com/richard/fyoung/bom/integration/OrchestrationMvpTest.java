package com.richard.fyoung.bom.integration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.mapper.BomTaskMapper;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P1 编排 MVP 核心验证测试。
 * <p>使用 H2 验证：状态机转换、任务队列投递/领取/完成/失败重试、结果存储。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OrchestrationMvpTest {

    @Autowired private BomJobMapper jobMapper;
    @Autowired private BomFileMapper fileMapper;
    @Autowired private BomTaskMapper taskMapper;
    @Autowired private BomMatchResultMapper resultMapper;
    @Autowired private BomJobStateMachine stateMachine;
    @Autowired private BomTaskQueue taskQueue;

    private static Long testJobId;

    @BeforeEach
    void setTenant() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @BeforeAll
    static void setup(@Autowired BomFileMapper fileMapper,
                      @Autowired BomJobMapper jobMapper) {
        TenantContext.set("test-tenant");
        try {
            BomFileDO file = new BomFileDO();
            file.setTenantId("test-tenant");
            file.setFileUuid("test-file-uuid");
            file.setPurpose("SOURCE");
            file.setOriginalName("test.xlsx");
            file.setStoragePath("bom/source/test.xlsx");
            file.setSizeBytes(1024L);
            file.setSha256("abcdef1234567890abcdef1234567890abcdef1234567890abcdef1234567890");
            file.setUploadedBy("tester");
            file.setCreatedAt(LocalDateTime.now());
            fileMapper.insert(file);

            BomJobDO job = new BomJobDO();
            job.setJobUuid("test-job-uuid");
            job.setTenantId("test-tenant");
            job.setOwnerId("tester");
            job.setOwnerDept("2");
            job.setCustomerCode("CUST001");
            job.setProjectNo("PROJ001");
            job.setBomType("OEM");
            job.setSourceFileId(file.getId());
            job.setOptions("{}");
            job.setStatus("CREATED");
            job.setProgress("{}");
            job.setStats("{}");
            job.setCreatedAt(LocalDateTime.now());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.insert(job);
            testJobId = job.getId();
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    @Order(1)
    void stateMachine_p1_mvp_happy_path() {
        // 验证 P1 MVP 完整路径
        stateMachine.transition(testJobId, "PARSING");
        assertEquals("PARSING", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "MAPPING");
        assertEquals("MAPPING", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "MAPPING_PENDING");
        assertEquals("MAPPING_PENDING", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "MATCHING_DET");
        assertEquals("MATCHING_DET", jobMapper.selectById(testJobId).getStatus());

        // P1 MVP: 跳过 MATCHING_PARAM/ADJUDICATING，经 P5 增强层到 REVIEW_READY
        stateMachine.transition(testJobId, "ASSEMBLING");
        assertEquals("ASSEMBLING", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "HISTORY_DET");
        assertEquals("HISTORY_DET", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "CROSS_CHECK");
        assertEquals("CROSS_CHECK", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "RISK_GRADING");
        assertEquals("RISK_GRADING", jobMapper.selectById(testJobId).getStatus());

        stateMachine.transition(testJobId, "REVIEW_READY");
        assertEquals("REVIEW_READY", jobMapper.selectById(testJobId).getStatus());
    }

    @Test
    @Order(2)
    void taskQueue_enqueue_poll_complete() {
        BomTaskDO task = taskQueue.enqueue(testJobId, "STEP", "PARSING", "{}");
        assertNotNull(task.getId());
        assertEquals("QUEUED", task.getStatus());
        assertEquals(0, task.getAttempts());

        BomTaskDO polled = taskQueue.poll();
        assertNotNull(polled, "应能领取到任务");
        assertEquals("RUNNING", polled.getStatus());
        assertEquals(1, polled.getAttempts());
        assertNotNull(polled.getLockedBy());

        taskQueue.complete(polled.getId());
        BomTaskDO done = taskMapper.selectById(polled.getId());
        assertEquals("DONE", done.getStatus());
    }

    @Test
    @Order(3)
    void taskQueue_fail_triggers_retry() {
        BomTaskDO task = taskQueue.enqueue(testJobId, "STEP", "MATCHING_DET", "{}");
        BomTaskDO polled = taskQueue.poll();
        assertNotNull(polled);

        taskQueue.fail(polled.getId(), "timeout error");
        BomTaskDO retried = taskMapper.selectById(polled.getId());
        assertEquals("QUEUED", retried.getStatus(), "第一次失败应重新排队");
        assertEquals("timeout error", retried.getLastError());
        assertTrue(retried.getRunAfter().isAfter(task.getCreatedAt()), "runAfter 应延后（退避）");
    }

    @Test
    @Order(4)
    void matchResult_insert_and_query() {
        BomMatchResultDO result = new BomMatchResultDO();
        result.setTenantId("test-tenant");
        result.setJobId(testJobId);
        result.setExtRowId("row-001");
        result.setSeq(1);
        result.setMaterialCode("20001234");
        result.setMajor("MAIN");
        result.setMatchStatus(1);
        result.setRiskLevel("GREEN");
        result.setReasonCodes("[]");
        resultMapper.insert(result);

        Long count = resultMapper.selectCount(
            new LambdaQueryWrapper<BomMatchResultDO>()
                .eq(BomMatchResultDO::getJobId, testJobId));
        assertTrue(count > 0, "应至少有 1 条结果记录");
    }

    @Test
    @Order(5)
    void stateMachine_illegal_transition_blocked() {
        // 当前状态是 REVIEW_READY（从 Order 1 设置），不能直接到 PARSING
        assertFalse(stateMachine.canTransition("REVIEW_READY", "PARSING"));
    }
}
