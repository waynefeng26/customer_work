package com.richard.fyoung.bom.agent;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Agent 驱动的任务执行器（替代原 {@code BomWorkerScheduler} + {@code BomTaskQueue}）。
 *
 * <p>重构前：Worker 轮询 → 领取 Task → 分发 StepHandler → 状态机推进 → 投递下一步。
 * 每个步骤是一个独立的 Task 行，状态机决定下一步走哪。</p>
 *
 * <p>重构后：直接启动一个 ReActAgent，给它初始指令（"请为任务 XXX 执行 BOM 转换"），
 * Agent 按 SOP 自主编排工具调用。整个流程在一次 {@code agent.call()} 中完成，
 * 不再需要任务队列和轮询。</p>
 *
 * <p>优势：</p>
 * <ul>
 *   <li>分叉点（如"是否启动 AI 增强"）由 LLM 依据工具返回的结构化事实决策，
 *       无需在状态机中硬编码条件</li>
 *   <li>异常恢复由 Agent 自主处理（SOP 中有异常处理指南）</li>
 *   <li>推理轮次大幅减少（4 个粗粒度工具 vs 9 个步骤）</li>
 *   <li>FlowGuard 中间件保证工具调用顺序不可违反，兼得自主性与安全性</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomAgentJobExecutor {

    private final BomConversionAgentFactory agentFactory;
    private final BomJobMapper jobMapper;

    /**
     * 异步执行 BOM 转换任务。
     *
     * <p>在独立线程中启动 Agent，不阻塞 API 请求线程。
     * 任务进度和结果通过数据库状态更新反映，前端轮询 job 状态。</p>
     *
     * <p>Agent 在遇到需要用户操作的步骤时（如列映射确认），会更新 job 状态为
     * MAPPING_PENDING / REVIEW_READY，本次执行结束。
     * 用户操作完成后，前端再次触发执行（从上次暂停点继续）。</p>
     *
     * @param jobId    任务 ID
     * @param tenantId 租户 ID（异步线程需要显式传播）
     */
    @Async("bomAgentExecutor")
    public void executeAsync(Long jobId, String tenantId) {
        TenantContext.runWith(tenantId, () -> execute(jobId));
    }

    /**
     * 同步执行 BOM 转换任务（供测试和内部调用）。
     */
    public void execute(Long jobId) {
        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            log.error("job not found: {}", jobId);
            return;
        }

        String jobUuid = job.getJobUuid();
        String sessionId = "bom-" + jobUuid;

        log.info("starting BOM agent execution: jobId={}, jobUuid={}, currentStatus={}",
            jobId, jobUuid, job.getStatus());

        ReActAgent agent = null;
        try {
            // 以数据库状态重建 FlowGuard 的"已完成工具"，避免恢复执行时被顺序校验误拦截
            agentFactory.prepareSession(sessionId, job.getStatus());
            agent = agentFactory.createAgent(jobId, jobUuid);

            // 构建初始指令——告诉 Agent 要处理哪个任务、当前状态
            String instruction = buildInstruction(job);

            RuntimeContext ctx = RuntimeContext.builder()
                .sessionId(sessionId)
                .build();

            // Agent 自主编排执行（同步阻塞等待完成，超时 30 分钟）
            Msg result = agent.call(instruction, ctx)
                .block(Duration.ofMinutes(30));

            // Agent 返回说明流程已完成或需要用户介入
            String resultText = result != null ? result.getTextContent() : "";
            log.info("BOM agent execution completed: jobId={}, result length={}",
                jobId, resultText.length());

            // 检查 job 最终状态
            job = jobMapper.selectById(jobId);
            if (job != null) {
                log.info("job {} final status: {}", jobUuid, job.getStatus());
            }

        } catch (Exception e) {
            log.error("BOM agent execution failed: jobId={}", jobId, e);
            markJobFailed(jobId, e.getMessage());
        } finally {
            agentFactory.releaseAgent(sessionId);
        }
    }

    /**
     * 用户确认列映射后，继续执行。
     *
     * <p>用户在 MAPPING_PENDING 状态确认列映射后调用。
     * Agent 从步骤 2（确定性匹配）开始继续执行。</p>
     */
    @Async("bomAgentExecutor")
    public void resumeAfterMappingConfirm(Long jobId, String tenantId) {
        TenantContext.runWith(tenantId, () -> {
            BomJobDO job = jobMapper.selectById(jobId);
            if (job == null || !"MAPPING_PENDING".equals(job.getStatus())) {
                log.warn("cannot resume: jobId={}, status={}",
                    jobId, job != null ? job.getStatus() : "null");
                return;
            }
            execute(jobId);
        });
    }

    private String buildInstruction(BomJobDO job) {
        String status = job.getStatus();

        // 根据当前状态决定从哪一步开始
        if ("CREATED".equals(status) || "PARSING".equals(status)) {
            return String.format(
                "请为任务执行 BOM 转换。任务 ID=%d，客户编码=%s，项目编号=%s。"
                + "请从步骤 1（解析文件与推断列映射）开始执行。",
                job.getId(), job.getCustomerCode(),
                job.getProjectNo() != null ? job.getProjectNo() : "无");
        }

        if ("MAPPING_PENDING".equals(status)) {
            return String.format(
                "任务 ID=%d 的列映射已由用户确认。请从步骤 2（执行确定性匹配）开始继续执行。",
                job.getId());
        }

        if ("MATCHING_DET".equals(status)) {
            return String.format(
                "任务 ID=%d 的确定性匹配已触发。请继续轮询等待匹配完成，然后执行后续步骤。",
                job.getId());
        }

        // 其他状态（FAILED 重试等）
        return String.format(
            "任务 ID=%d 当前状态为 %s。请根据 SOP 判断应执行的步骤并继续。",
            job.getId(), status);
    }

    private void markJobFailed(Long jobId, String errorMessage) {
        BomJobDO job = jobMapper.selectById(jobId);
        if (job != null && !"FAILED".equals(job.getStatus()) && !"CANCELLED".equals(job.getStatus())) {
            job.setStatus("FAILED");
            job.setErrorMessage("Agent execution failed: " + errorMessage);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
        }
    }
}
