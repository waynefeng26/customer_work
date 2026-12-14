package com.richard.fyoung.bom.agent.tools;

import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.enums.ErrorKind;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

/**
 * 工具前置条件校验——替代原 BomFlowGuardMiddleware 的顺序硬校验。
 *
 * <p>每个工具在入口处校验，根据 job.status 判断是否允许执行。失败时返回错误消息（非 null），成功时返回 null。
 * 各工具的入口状态见 {@link BomJobSteps}。除正常入口状态外，还允许两类"续跑"：</p>
 * <ul>
 *   <li><b>失败续跑</b>：任务为 {@code FAILED}，且 {@code failed_step} 恰为该工具对应的步骤，
 *       错误类型非 FATAL、未超过重试上限、续跑所需的前置数据齐全；</li>
 *   <li><b>中断续跑</b>：{@code run_deterministic_match} 在 {@code MATCHING_DET} 且结果尚未同步，
 *       但任务长时间无进展（进程中途退出）。</li>
 * </ul>
 */
public final class ToolPreconditions {

    /** 失败后最多续跑次数，防止智能体对确定无法恢复的问题无限重试 */
    public static final int MAX_RETRIES = 10;

    /** 默认的"无进展即视为中断"阈值（分钟），与 bom.step-timeout-minutes 默认值一致 */
    public static final int DEFAULT_STALE_MINUTES = 10;

    private ToolPreconditions() {}

    public static String check(String toolName, BomJobDO job) {
        return check(toolName, job, DEFAULT_STALE_MINUTES);
    }

    /**
     * 检查工具前置条件。
     *
     * @param toolName     工具名
     * @param job          当前任务实体
     * @param staleMinutes MATCHING_DET 无进展多少分钟后允许重新进入
     * @return 错误消息（null 表示通过）
     */
    public static String check(String toolName, BomJobDO job, int staleMinutes) {
        if (job == null) {
            return "任务不存在";
        }
        Optional<BomJobSteps.Step> stepOpt = BomJobSteps.byTool(toolName);
        if (stepOpt.isEmpty()) {
            return null;
        }
        BomJobSteps.Step step = stepOpt.get();
        String status = job.getStatus();
        Set<String> allowed = step.entryStatuses();

        if (status != null && allowed.contains(status)) {
            // 确定性匹配"进行中/被中断"与"已完成"共用 MATCHING_DET，靠 ext_result_synced 区分
            if ("MATCHING_DET".equals(status) && !BomToolNames.RUN_DETERMINISTIC_MATCH.equals(toolName)
                    && Boolean.FALSE.equals(job.getExtResultSynced())) {
                return "确定性匹配尚未完成（执行中或被中断），请先调用 run_deterministic_match 完成匹配";
            }
            return null;
        }

        if ("FAILED".equals(status)) {
            return checkResumable(step, job);
        }

        if (BomToolNames.RUN_DETERMINISTIC_MATCH.equals(toolName)
                && "MATCHING_DET".equals(status) && Boolean.FALSE.equals(job.getExtResultSynced())) {
            if (isStale(job, staleMinutes)) {
                return null;
            }
            return "确定性匹配正在执行中（最近 " + staleMinutes + " 分钟内仍有进展），请勿重复调用，稍后用 get_job_status 查看进度";
        }

        return String.format("前置条件不满足：工具 %s 要求任务状态为 %s，当前状态为 %s",
            toolName, allowed, status);
    }

    /**
     * 任务处于 FAILED 时，指定步骤能否从失败位置续跑。
     *
     * @return 错误消息（null 表示可续跑）
     */
    public static String checkResumable(BomJobSteps.Step step, BomJobDO job) {
        String failedStep = job.getFailedStep();
        if (failedStep == null || failedStep.isBlank()) {
            return "任务已失败，但没有失败位置记录（旧版本任务），无法续跑，请新建任务";
        }
        if (!failedStep.equals(step.failedStep())) {
            String hint = BomJobSteps.byFailedStep(failedStep)
                .map(s -> "，应调用 " + s.toolName() + " 续跑").orElse("");
            return "任务失败于【" + failedStep + "】步骤，本工具（" + step.toolName() + "）不能从该位置续跑" + hint;
        }
        if (ErrorKind.ofOrDefault(job.getErrorKind()) == ErrorKind.FATAL) {
            return "任务失败原因不可续跑（" + nullToEmpty(job.getErrorMessage()) + "），请新建任务";
        }
        int retries = job.getRetryCount() == null ? 0 : job.getRetryCount();
        if (retries >= MAX_RETRIES) {
            return "该任务已续跑 " + retries + " 次仍失败，请人工排查后再新建任务";
        }
        String missing = missingPrerequisite(step.toolName(), job);
        if (missing != null) {
            return "无法续跑：" + missing;
        }
        return null;
    }

    private static String missingPrerequisite(String toolName, BomJobDO job) {
        switch (toolName) {
            case BomToolNames.PARSE_BOM_FILE:
                return job.getSourceFileId() == null ? "源文件记录缺失" : null;
            case BomToolNames.RUN_DETERMINISTIC_MATCH:
                return job.getColumnMapping() == null || job.getColumnMapping().isBlank()
                    ? "列映射尚未确认" : null;
            case BomToolNames.RUN_AI_ENHANCEMENT:
            case BomToolNames.GENERATE_REVIEW_WORKBOOK:
                return Boolean.TRUE.equals(job.getExtResultSynced()) ? null : "确定性匹配结果尚未写入";
            default:
                return null;
        }
    }

    private static boolean isStale(BomJobDO job, int staleMinutes) {
        LocalDateTime updatedAt = job.getUpdatedAt();
        return updatedAt != null && updatedAt.isBefore(LocalDateTime.now().minusMinutes(staleMinutes));
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
