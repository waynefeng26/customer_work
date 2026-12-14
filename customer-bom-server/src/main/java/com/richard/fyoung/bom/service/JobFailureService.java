package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.tools.BomJobSteps;
import com.richard.fyoung.bom.agent.tools.ToolPreconditions;
import com.richard.fyoung.bom.client.BomServiceException;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.enums.ErrorKind;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeoutException;

/**
 * 任务失败 / 续跑的统一入口。
 *
 * <ul>
 *   <li>{@link #enter}：工具入口——校验前置条件，任务处于 FAILED 且可续跑时，用条件更新原子地恢复到步骤入口状态；</li>
 *   <li>{@link #fail}：工具异常出口——任务置 FAILED，记录失败步骤 / 类型，并返回带 {@code nextAction} 的错误 JSON；</li>
 *   <li>{@link #resumeForRetry}：REST 重试入口，语义与 {@link #enter} 的续跑一致。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobFailureService {

    private final BomJobMapper jobMapper;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    /**
     * 工具入口。
     *
     * @return 错误消息；null 表示放行（必要时已完成 FAILED → 入口状态的恢复）
     */
    public String enter(BomJobDO job, String toolName) {
        String error = ToolPreconditions.check(toolName, job, bomProperties.getStepTimeoutMinutes());
        if (error != null) {
            return error;
        }
        if ("FAILED".equals(job.getStatus())) {
            BomJobSteps.Step step = BomJobSteps.byTool(toolName).orElseThrow();
            if (!resume(job, step)) {
                return "任务状态已被其他操作改变（可能正在被另一次调用续跑），请用 get_job_status 重新查询";
            }
            log.info("job {} resumed from FAILED at step {} -> {}", job.getJobUuid(), step.failedStep(), step.resumeStatus());
        }
        return null;
    }

    /**
     * REST 重试：把 FAILED 任务恢复到失败步骤的入口状态。
     *
     * @throws IllegalStateException 状态不允许续跑（消息面向用户）
     */
    public void resumeForRetry(BomJobDO job) {
        if (!"FAILED".equals(job.getStatus())) {
            throw new IllegalStateException("只有失败的任务可以重试，当前状态: " + job.getStatus());
        }
        if (job.getFailedStep() == null || job.getFailedStep().isBlank()) {
            // 旧版本失败的任务没有失败位置：保持原有语义，重置到 CREATED 重新开始
            jobMapper.update(null, new LambdaUpdateWrapper<BomJobDO>()
                .eq(BomJobDO::getId, job.getId())
                .eq(BomJobDO::getStatus, "FAILED")
                .set(BomJobDO::getStatus, "CREATED")
                .set(BomJobDO::getErrorMessage, null)
                .set(BomJobDO::getUpdatedAt, LocalDateTime.now()));
            log.info("job {} retry (legacy, no failed_step): status reset to CREATED", job.getJobUuid());
            return;
        }
        BomJobSteps.Step step = BomJobSteps.byFailedStep(job.getFailedStep())
            .orElseThrow(() -> new IllegalStateException("未知的失败步骤: " + job.getFailedStep()));
        String error = ToolPreconditions.checkResumable(step, job);
        if (error != null) {
            throw new IllegalStateException(error);
        }
        if (!resume(job, step)) {
            throw new IllegalStateException("任务状态已变化，请刷新后重试");
        }
        log.info("job {} retry: resumed to {} (failed step {})", job.getJobUuid(), step.resumeStatus(), step.failedStep());
    }

    /** 任务能否被续跑（供状态展示：重试按钮 / 智能体提示）。 */
    public static boolean isRetryable(BomJobDO job) {
        if (job == null || !"FAILED".equals(job.getStatus())) {
            return false;
        }
        if (job.getFailedStep() == null || job.getFailedStep().isBlank()) {
            return true; // 旧任务：重试 = 重新开始
        }
        return BomJobSteps.byFailedStep(job.getFailedStep())
            .map(s -> ToolPreconditions.checkResumable(s, job) == null)
            .orElse(false);
    }

    private boolean resume(BomJobDO job, BomJobSteps.Step step) {
        int updated = jobMapper.update(null, new LambdaUpdateWrapper<BomJobDO>()
            .eq(BomJobDO::getId, job.getId())
            .eq(BomJobDO::getStatus, "FAILED")
            .eq(BomJobDO::getFailedStep, step.failedStep())
            .set(BomJobDO::getStatus, step.resumeStatus())
            .set(BomJobDO::getErrorMessage, null)
            .set(BomJobDO::getFailedStep, null)
            .set(BomJobDO::getErrorKind, null)
            .setSql("retry_count = retry_count + 1")
            .set(BomJobDO::getUpdatedAt, LocalDateTime.now()));
        if (updated != 1) {
            return false;
        }
        // 同步内存实体，避免工具后续 updateById 用过期状态覆盖
        job.setStatus(step.resumeStatus());
        job.setErrorMessage(null);
        job.setFailedStep(null);
        job.setErrorKind(null);
        job.setRetryCount((job.getRetryCount() == null ? 0 : job.getRetryCount()) + 1);
        return true;
    }

    /**
     * 工具异常出口：任务置 FAILED 并返回给智能体的错误 JSON。
     *
     * <p>用条件更新而非 {@code updateById}：不会用过期实体覆盖其他字段，不会覆盖用户已取消的任务，
     * 也能真正把 extJobId 置为 NULL（updateById 默认忽略 null 字段）。</p>
     *
     * @param failedStep    失败所处步骤，取 {@link BomJobSteps.Step#failedStep()}
     * @param clearExtJobId 匹配服务侧的 bomId 已不可复用时置空
     */
    public String fail(BomJobDO job, String failedStep, ErrorKind kind, String message, boolean clearExtJobId) {
        try {
            LambdaUpdateWrapper<BomJobDO> wrapper = new LambdaUpdateWrapper<BomJobDO>()
                .eq(BomJobDO::getId, job.getId())
                .ne(BomJobDO::getStatus, "CANCELLED")
                .set(BomJobDO::getStatus, "FAILED")
                .set(BomJobDO::getErrorMessage, message)
                .set(BomJobDO::getFailedStep, failedStep)
                .set(BomJobDO::getErrorKind, kind.name())
                .set(BomJobDO::getUpdatedAt, LocalDateTime.now());
            if (clearExtJobId) {
                wrapper.set(BomJobDO::getExtJobId, null);
            }
            jobMapper.update(null, wrapper);
        } catch (Exception ex) {
            log.error("failed to mark job {} as FAILED", job.getJobUuid(), ex);
        }
        return failureResult(message, kind, failedStep);
    }

    /** 失败结果 JSON：带类型与下一步指引，避免智能体新建任务或让用户重传文件。 */
    public String failureResult(String message, ErrorKind kind, String failedStep) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", false);
        result.put("error", message);
        result.put("errorKind", kind.name());
        result.put("failedStep", failedStep);
        result.put("retryable", kind != ErrorKind.FATAL);
        String tool = BomJobSteps.byFailedStep(failedStep).map(BomJobSteps.Step::toolName).orElse("对应工具");
        result.put("nextAction", switch (kind) {
            case RETRYABLE -> "这是可重试的失败。请先向用户说明原因；问题排除后直接再次调用 " + tool
                + "(jobId) 即可从失败步骤续跑，已完成的解析/列映射/匹配结果都会保留。"
                + "不要新建任务，也不要让用户重新上传文件。";
            case NEEDS_FIX -> "需要先修复上述数据或配置问题；修复后直接再次调用 " + tool
                + "(jobId) 续跑。如问题出在源文件本身，才需要用户重新上传并新建任务。";
            case FATAL -> "该失败不可续跑，请向用户说明原因并建议新建任务。";
        });
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
        }
    }

    /** 按异常归类失败类型。 */
    public static ErrorKind classify(Throwable e) {
        Throwable t = e;
        while (t != null) {
            if (t instanceof BomServiceException bse) {
                int status = bse.getHttpStatus();
                if (status == 401 || status == 403 || status >= 500 || status == 408 || status == 429) {
                    return ErrorKind.RETRYABLE;
                }
                String msg = bse.getMessage() == null ? "" : bse.getMessage();
                // 下游同步校验 Excel：格式 / 模板问题需先修复
                if (msg.contains("导入数据格式错误") || msg.contains("模板") || msg.contains("重复导入")) {
                    return ErrorKind.NEEDS_FIX;
                }
                // 下游读不到文件（地址不可达等）：环境问题，修复后可直接重试
                if (msg.contains("读取excel文件失败")) {
                    return ErrorKind.RETRYABLE;
                }
                // 其余下游业务拒绝（200 + success=false）或 4xx：多为入参 / 数据问题；status=0 为包装的底层异常
                return status == 0 ? ErrorKind.RETRYABLE : ErrorKind.NEEDS_FIX;
            }
            if (t instanceof ResourceAccessException || t instanceof IOException || t instanceof TimeoutException) {
                return ErrorKind.RETRYABLE;
            }
            t = t.getCause() == t ? null : t.getCause();
        }
        return ErrorKind.RETRYABLE;
    }
}
