package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomTaskMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * BOM 任务队列（对应设计文档 §4.3）。
 * <p>使用 MySQL {@code FOR UPDATE SKIP LOCKED} 实现轻量级分布式任务领取，
 * 不引入 MQ 中间件。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomTaskQueue {

    private final BomTaskMapper taskMapper;
    private final BomJobMapper jobMapper;
    private final BomProperties properties;

    /**
     * 领取一个可执行任务。
     * 在单一事务内 SELECT FOR UPDATE SKIP LOCKED + UPDATE。
     * @return 领取到的任务，或 null
     */
    @Transactional
    public BomTaskDO poll() {
        String workerId = generateWorkerId();
        BomTaskDO task = taskMapper.pollAndLock(workerId, properties.getPerJobLlmLimit());
        if (task == null) return null;

        task.setStatus("RUNNING");
        task.setLockedBy(workerId);
        task.setLockedAt(LocalDateTime.now());
        task.setAttempts(task.getAttempts() + 1);
        // 领取之后的写入回到任务所属租户的上下文里，保持行级过滤生效
        TenantContext.runWith(task.getTenantId(), () -> taskMapper.updateById(task));

        log.debug("polled task: id={}, type={}, step={}, jobId={}",
            task.getId(), task.getTaskType(), task.getStep(), task.getJobId());
        return task;
    }

    /**
     * 标记任务完成。
     */
    @Transactional
    public void complete(Long taskId) {
        BomTaskDO task = taskMapper.selectById(taskId);
        if (task == null) return;
        task.setStatus("DONE");
        taskMapper.updateById(task);
        log.info("task completed: id={}, step={}", taskId, task.getStep());
    }

    /**
     * 标记任务失败，安排重试（指数退避）。
     * 如果已达最大重试次数，标记为 FAILED 并更新 job 状态。
     */
    @Transactional
    public void fail(Long taskId, String errorMessage) {
        BomTaskDO task = taskMapper.selectById(taskId);
        if (task == null) return;

        if (task.getAttempts() < properties.getMaxStepRetries()) {
            int[] backoffs = {10, 60, 300};
            int delaySec = backoffs[Math.min(task.getAttempts() - 1, backoffs.length - 1)];
            task.setStatus("QUEUED");
            task.setRunAfter(LocalDateTime.now().plusSeconds(delaySec));
            task.setLockedBy(null);
            task.setLockedAt(null);
            task.setLastError(errorMessage);
            taskMapper.updateById(task);
            log.warn("task will retry: id={}, attempt={}, delayS={}", taskId, task.getAttempts(), delaySec);
        } else {
            task.setStatus("FAILED");
            task.setLastError(errorMessage);
            taskMapper.updateById(task);

            BomJobDO job = jobMapper.selectById(task.getJobId());
            if (job != null && !"FAILED".equals(job.getStatus()) && !"CANCELLED".equals(job.getStatus())) {
                job.setStatus("FAILED");
                job.setErrorMessage(String.format("Step %s failed after %d attempts: %s",
                    task.getStep(), task.getAttempts(), errorMessage));
                job.setUpdatedAt(LocalDateTime.now());
                jobMapper.updateById(job);
            }
            log.error("task failed permanently: id={}, step={}, attempts={}", taskId, task.getStep(), task.getAttempts());
        }
    }

    /**
     * 投递新任务到队列。
     */
    @Transactional
    public BomTaskDO enqueue(Long jobId, String taskType, String step, String payloadJson) {
        BomTaskDO task = new BomTaskDO();
        task.setJobId(jobId);
        task.setTaskType(taskType);
        task.setStep(step);
        task.setPayload(payloadJson);
        task.setStatus("QUEUED");
        task.setPriority(100);
        task.setAttempts(0);
        task.setRunAfter(LocalDateTime.now());
        task.setCreatedAt(LocalDateTime.now());
        taskMapper.insert(task);
        log.debug("enqueued task: id={}, type={}, step={}, jobId={}", task.getId(), taskType, step, jobId);
        return task;
    }

    /**
     * 回收僵死任务（由定时器调用）。
     */
    @Transactional
    public int recoverStaleTasks() {
        int recovered = taskMapper.recoverStaleTasks(properties.getStepTimeoutMinutes());
        if (recovered > 0) {
            log.warn("recovered {} stale tasks", recovered);
        }
        return recovered;
    }

    private String generateWorkerId() {
        return "worker-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
