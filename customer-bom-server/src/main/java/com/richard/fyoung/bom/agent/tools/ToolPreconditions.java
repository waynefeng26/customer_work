package com.richard.fyoung.bom.agent.tools;

import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;

import java.util.Map;
import java.util.Set;

/**
 * 工具前置条件校验——替代原 BomFlowGuardMiddleware 的顺序硬校验。
 *
 * <p>每个工具在入口处调用 {@link #check}，根据 job.status 判断是否允许执行。
 * 失败时返回错误消息（非 null），成功时返回 null。</p>
 */
public final class ToolPreconditions {

    private ToolPreconditions() {}

    /**
     * 各工具允许执行的 job 状态集合。
     *
     * <ul>
     *   <li>parse_bom_file: CREATED（首次执行）或 PARSING（重试）</li>
     *   <li>run_deterministic_match: MAPPING（映射已确认）</li>
     *   <li>run_ai_enhancement: MATCHING_DET（确定性匹配完成后，工具内部推进）</li>
     *   <li>generate_review_workbook: MATCHING_DET（无需 AI 增强时）或 MATCHING_PARAM/ADJUDICATING/ASSEMBLING（AI 增强完成后）</li>
     * </ul>
     */
    static final Map<String, Set<String>> ALLOWED_STATUSES = Map.of(
        BomToolNames.PARSE_BOM_FILE,
            Set.of("CREATED", "PARSING"),
        BomToolNames.RUN_DETERMINISTIC_MATCH,
            Set.of("MAPPING"),
        BomToolNames.RUN_AI_ENHANCEMENT,
            Set.of("MATCHING_DET"),
        BomToolNames.GENERATE_REVIEW_WORKBOOK,
            Set.of("MATCHING_DET", "MATCHING_PARAM", "ADJUDICATING", "ASSEMBLING")
    );

    /**
     * 检查工具前置条件。
     *
     * @param toolName 工具名
     * @param job      当前任务实体
     * @return 错误消息（null 表示通过）
     */
    public static String check(String toolName, BomJobDO job) {
        if (job == null) {
            return "任务不存在";
        }
        Set<String> allowed = ALLOWED_STATUSES.get(toolName);
        if (allowed == null) {
            return null;
        }
        String currentStatus = job.getStatus();
        if (currentStatus == null || !allowed.contains(currentStatus)) {
            return String.format("前置条件不满足：工具 %s 要求任务状态为 %s，当前状态为 %s",
                toolName, allowed, currentStatus);
        }
        return null;
    }
}
