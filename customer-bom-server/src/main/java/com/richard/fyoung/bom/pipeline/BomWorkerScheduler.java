package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Worker 调度器（对应设计文档 §4.2、§4.3）。
 * <p>以固定间隔轮询任务队列，领取 → 执行 → 完成/失败。</p>
 *
 * @deprecated Agent 编排模式（{@code bom.agent-enabled=true}，默认开启）下不再使用。
 *     被 {@code com.richard.fyoung.bom.agent.BomAgentJobExecutor} 替代。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "bom.agent-enabled", havingValue = "false")
@Deprecated
public class BomWorkerScheduler {

    private final BomTaskQueue taskQueue;
    private final BomJobStateMachine stateMachine;
    private final BomJobMapper jobMapper;

    /**
     * 主循环：领取并执行任务。
     */
    @Scheduled(fixedDelayString = "${bom.worker-poll-interval-ms:5000}")
    public void pollAndExecute() {
        BomTaskDO task = taskQueue.poll();
        if (task == null) return;

        // Worker 线程没有请求上下文：任务后续所有读写（job、步骤处理器、完成/失败/续投）
        // 都在任务所属租户下执行，行级过滤才不会 fail-closed 也不会串租户。
        TenantContext.runWith(task.getTenantId(), () -> {
            try {
                executeTask(task);
            } catch (Exception e) {
                log.error("task execution error: taskId={}, step={}", task.getId(), task.getStep(), e);
                taskQueue.fail(task.getId(), e.getMessage());
            }
        });
    }

    /**
     * 僵死任务回收（每分钟）。
     */
    @Scheduled(fixedRate = 60_000)
    public void recoverStaleTasks() {
        taskQueue.recoverStaleTasks();
    }

    private void executeTask(BomTaskDO task) {
        BomJobDO job = jobMapper.selectById(task.getJobId());
        if (job == null) {
            log.warn("job not found for task: taskId={}, jobId={}", task.getId(), task.getJobId());
            taskQueue.complete(task.getId());
            return;
        }

        if ("CANCELLED".equals(job.getStatus())) {
            log.info("job cancelled, skipping task: taskId={}, jobId={}", task.getId(), task.getJobId());
            taskQueue.complete(task.getId());
            return;
        }

        StepHandler handler = stateMachine.getStepHandler(task.getStep());
        if (handler == null) {
            log.warn("no handler for step: {}", task.getStep());
            taskQueue.complete(task.getId());
            return;
        }

        handler.cleanupPrevious(job);
        StepResult result = handler.execute(job);

        switch (result.getOutcome()) {
            case SUCCESS -> {
                taskQueue.complete(task.getId());
                stateMachine.transition(job.getId(), result.getNextStatus());
                if (stateMachine.isWorkerStep(result.getNextStatus())) {
                    taskQueue.enqueue(job.getId(), "STEP", result.getNextStatus(), "{}");
                }
            }
            case WAIT_USER -> {
                taskQueue.complete(task.getId());
                stateMachine.transition(job.getId(), result.getNextStatus());
            }
            case FAILED -> {
                taskQueue.fail(task.getId(), result.getErrorMessage());
            }
        }
    }
}
