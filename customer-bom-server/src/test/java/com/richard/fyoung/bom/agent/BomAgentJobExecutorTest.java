package com.richard.fyoung.bom.agent;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * BomAgentJobExecutor 单元测试。
 *
 * <p>验证：</p>
 * <ul>
 *   <li>CREATED 状态任务 → 从步骤 1 开始</li>
 *   <li>MAPPING_PENDING 状态任务 → 从步骤 2 开始</li>
 *   <li>任务不存在时不抛异常</li>
 *   <li>Agent 异常时标记任务为 FAILED</li>
 * </ul>
 */
class BomAgentJobExecutorTest {

    private BomAgentJobExecutor executor;
    private BomConversionAgentFactory agentFactory;
    private BomJobMapper jobMapper;

    @BeforeEach
    void setUp() {
        agentFactory = mock(BomConversionAgentFactory.class);
        jobMapper = mock(BomJobMapper.class);
        executor = new BomAgentJobExecutor(agentFactory, jobMapper);
    }

    @Test
    void execute_jobNotFound_logsAndReturns() {
        when(jobMapper.selectById(999L)).thenReturn(null);

        // 不抛异常
        assertDoesNotThrow(() -> executor.execute(999L));

        // 不创建 Agent
        verify(agentFactory, never()).createAgent(anyLong(), anyString());
    }

    @Test
    void execute_createdJob_callsAgentWithStep1Instruction() {
        BomJobDO job = createJob(1L, "test-uuid-1", "CREATED");
        when(jobMapper.selectById(1L)).thenReturn(job);

        Msg doneMsg = Msg.builder().role(MsgRole.ASSISTANT)
            .content(TextBlock.builder().text("done").build()).build();
        ReActAgent agent = mock(ReActAgent.class);
        when(agent.call(anyString(), any(RuntimeContext.class))).thenReturn(Mono.just(doneMsg));
        when(agentFactory.createAgent(1L, "test-uuid-1")).thenReturn(agent);

        executor.execute(1L);

        // 验证 Agent 被创建并调用
        verify(agentFactory).createAgent(1L, "test-uuid-1");
        verify(agent).call(argThat((String instruction) ->
            instruction.contains("步骤 1") && instruction.contains("test-customer")), any(RuntimeContext.class));
        verify(agentFactory).releaseAgent("bom-test-uuid-1");
    }

    @Test
    void execute_mappingPendingJob_callsAgentWithStep2Instruction() {
        BomJobDO job = createJob(2L, "test-uuid-2", "MAPPING_PENDING");
        when(jobMapper.selectById(2L)).thenReturn(job);

        Msg doneMsg = Msg.builder().role(MsgRole.ASSISTANT)
            .content(TextBlock.builder().text("done").build()).build();
        ReActAgent agent = mock(ReActAgent.class);
        when(agent.call(anyString(), any(RuntimeContext.class))).thenReturn(Mono.just(doneMsg));
        when(agentFactory.createAgent(2L, "test-uuid-2")).thenReturn(agent);

        executor.execute(2L);

        verify(agent).call(argThat((String instruction) ->
            instruction.contains("步骤 2") && instruction.contains("列映射已由用户确认")), any(RuntimeContext.class));
        // 恢复执行前必须以 DB 状态重建 FlowGuard 会话
        verify(agentFactory).prepareSession("bom-test-uuid-2", "MAPPING_PENDING");
    }

    @Test
    void execute_agentThrows_marksJobFailed() {
        BomJobDO job = createJob(3L, "test-uuid-3", "CREATED");
        when(jobMapper.selectById(3L)).thenReturn(job);

        ReActAgent agent = mock(ReActAgent.class);
        when(agent.call(anyString(), any(RuntimeContext.class))).thenReturn(Mono.error(new RuntimeException("LLM timeout")));
        when(agentFactory.createAgent(3L, "test-uuid-3")).thenReturn(agent);

        executor.execute(3L);

        // 验证标记为 FAILED
        verify(jobMapper, atLeast(2)).selectById(3L);
        verify(jobMapper).updateById(argThat((BomJobDO j) ->
            "FAILED".equals(j.getStatus())
                && j.getErrorMessage().contains("LLM timeout")));
        // 验证清理
        verify(agentFactory).releaseAgent("bom-test-uuid-3");
    }

    @Test
    void execute_completedAgent_releasesSession() {
        BomJobDO job = createJob(4L, "test-uuid-4", "CREATED");
        when(jobMapper.selectById(4L)).thenReturn(job);

        Msg doneMsg = Msg.builder().role(MsgRole.ASSISTANT)
            .content(TextBlock.builder().text("BOM 转换完成").build()).build();
        ReActAgent agent = mock(ReActAgent.class);
        when(agent.call(anyString(), any(RuntimeContext.class))).thenReturn(Mono.just(doneMsg));
        when(agentFactory.createAgent(4L, "test-uuid-4")).thenReturn(agent);

        executor.execute(4L);

        verify(agentFactory).releaseAgent("bom-test-uuid-4");
    }

    @Test
    void execute_agentFinishesButJobStuckInMatchingDet_marksJobFailed() {
        // 工具失败（返回 success=false）时 Agent 会正常结束，任务却停在中间态
        BomJobDO job = createJob(5L, "test-uuid-5", "MATCHING_DET");
        when(jobMapper.selectById(5L)).thenReturn(job);

        Msg doneMsg = Msg.builder().role(MsgRole.ASSISTANT)
            .content(TextBlock.builder().text("匹配失败，请稍后重试").build()).build();
        ReActAgent agent = mock(ReActAgent.class);
        when(agent.call(anyString(), any(RuntimeContext.class))).thenReturn(Mono.just(doneMsg));
        when(agentFactory.createAgent(5L, "test-uuid-5")).thenReturn(agent);

        executor.execute(5L);

        verify(jobMapper).updateById(argThat((BomJobDO j) ->
            "FAILED".equals(j.getStatus())
                && j.getErrorMessage().contains("MATCHING_DET")));
        assertFalse(executor.isRunning(5L));
    }

    @Test
    void execute_agentFinishesAtStableStatus_doesNotTouchJob() {
        BomJobDO job = createJob(6L, "test-uuid-6", "REVIEW_READY");
        when(jobMapper.selectById(6L)).thenReturn(job);

        Msg doneMsg = Msg.builder().role(MsgRole.ASSISTANT)
            .content(TextBlock.builder().text("done").build()).build();
        ReActAgent agent = mock(ReActAgent.class);
        when(agent.call(anyString(), any(RuntimeContext.class))).thenReturn(Mono.just(doneMsg));
        when(agentFactory.createAgent(6L, "test-uuid-6")).thenReturn(agent);

        executor.execute(6L);

        verify(jobMapper, never()).updateById(any(BomJobDO.class));
    }

    private BomJobDO createJob(Long id, String uuid, String status) {
        BomJobDO job = new BomJobDO();
        job.setId(id);
        job.setJobUuid(uuid);
        job.setStatus(status);
        job.setCustomerCode("test-customer");
        job.setProjectNo("PRJ-001");
        job.setTenantId("default");
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        return job;
    }
}
