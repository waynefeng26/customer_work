package com.richard.fyoung.bom.agent.tools;

import com.richard.fyoung.bom.agent.BomToolNames;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 智能体工具对应的任务步骤定义——入口状态、失败位置、续跑恢复状态的唯一来源。
 *
 * <p>工具失败时任务置为 {@code FAILED} 并记录 {@code failed_step}；之后再次调用同一工具（或 REST 重试）
 * 会把状态恢复为 {@link Step#resumeStatus()}，从该步骤继续，无需新建任务。</p>
 */
public final class BomJobSteps {

    private BomJobSteps() {}

    /**
     * @param toolName      工具名
     * @param label         面向用户的步骤名
     * @param entryStatuses 正常执行允许的任务状态
     * @param failedStep    该步骤失败时写入 bom_job.failed_step 的值
     * @param resumeStatus  从失败态续跑时恢复到的状态（必须落在 entryStatuses 内）
     */
    public record Step(String toolName, String label, Set<String> entryStatuses,
                       String failedStep, String resumeStatus) {}

    public static final List<Step> ALL = List.of(
        new Step(BomToolNames.PARSE_BOM_FILE, "文件解析与列映射",
            Set.of("CREATED", "PARSING"), "PARSING", "CREATED"),
        new Step(BomToolNames.RUN_DETERMINISTIC_MATCH, "确定性匹配",
            Set.of("MAPPING"), "MATCHING_DET", "MAPPING"),
        new Step(BomToolNames.RUN_AI_ENHANCEMENT, "AI 增强",
            Set.of("MATCHING_DET"), "MATCHING_PARAM", "MATCHING_DET"),
        new Step(BomToolNames.GENERATE_REVIEW_WORKBOOK, "审核工作簿生成",
            Set.of("MATCHING_DET", "MATCHING_PARAM", "ADJUDICATING", "ASSEMBLING"), "ASSEMBLING", "ASSEMBLING")
    );

    public static Optional<Step> byTool(String toolName) {
        return ALL.stream().filter(s -> s.toolName().equals(toolName)).findFirst();
    }

    public static Optional<Step> byFailedStep(String failedStep) {
        return ALL.stream().filter(s -> s.failedStep().equals(failedStep)).findFirst();
    }
}
