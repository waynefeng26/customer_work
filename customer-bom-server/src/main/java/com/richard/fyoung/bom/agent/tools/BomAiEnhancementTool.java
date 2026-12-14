package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.enhance.CrossValidator;
import com.richard.fyoung.bom.enhance.Level0HistoryMatcher;
import com.richard.fyoung.bom.enhance.Level4ParamMatcher;
import com.richard.fyoung.bom.enhance.RiskGrader;
import com.richard.fyoung.bom.service.JobFailureService;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 复合工具：AI 增强全流程（对应原 HISTORY_DET + MATCHING_PARAM + CROSS_CHECK + RISK_GRADING 四个步骤）。
 *
 * <p>将原 4 个独立 StepHandler 的逻辑合并为一次工具调用，内部按确定顺序执行：
 * Level 0 历史匹配 → Level 4 参数匹配（Jev/LLM）→ 交叉校验 → 风险分级。</p>
 *
 * <p>虽然内部可能使用 Jev 或 LLM（参数匹配），但从主 Agent 视角这是一次工具调用，
 * 不额外消耗主 Agent 的推理轮次。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomAiEnhancementTool {

    private final Level0HistoryMatcher historyMatcher;
    private final Level4ParamMatcher paramMatcher;
    private final CrossValidator crossValidator;
    private final RiskGrader riskGrader;
    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;
    private final JobFailureService failureService;

    @Tool(name = BomToolNames.RUN_AI_ENHANCEMENT, description = "对未匹配行执行 AI 增强全流程。"
        + "内部按固定顺序完成 4 个阶段：Level 0 历史确认复用 → Level 4 参数匹配（Jev 分类 + 参数抽取）→ "
        + "交叉校验（已匹配行的参数一致性检查）→ 风险分级（逐行标注 GREEN/YELLOW/ORANGE/RED/GRAY）。"
        + "返回增强统计，包含各阶段命中数和最终风险分布。"
        + "此工具仅在确定性匹配有未匹配行时调用。"
        + "若上次执行失败（任务状态 FAILED、failedStep=MATCHING_PARAM），问题排除后直接再次调用本工具即可续跑，只会处理仍未匹配的行。")
    public String runAiEnhancement(
            @ToolParam(name = "jobId", description = "BOM 转换任务 ID") Long jobId) {

        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            return errorResult("任务不存在: " + jobId);
        }

        String preconditionError = failureService.enter(job, BomToolNames.RUN_AI_ENHANCEMENT);
        if (preconditionError != null) {
            return errorResult(preconditionError);
        }

        try {
            // 检查是否有未匹配行
            long unmatchedCount = resultMapper.selectCount(
                new LambdaQueryWrapper<BomMatchResultDO>()
                    .eq(BomMatchResultDO::getJobId, jobId)
                    .eq(BomMatchResultDO::getMatchStatus, 0));

            if (unmatchedCount == 0) {
                // 没有未匹配行，仍需执行交叉校验和风险分级
                CrossValidator.CrossCheckSummary crossSummary = null;
                if (bomProperties.isEnableCrossCheck()) {
                    crossSummary = crossValidator.crossCheck(jobId);
                    log.info("job {} cross-check (no gray): {} warn, {} fail",
                        job.getJobUuid(), crossSummary.getWarnRows(), crossSummary.getFailRows());
                }

                RiskGrader.GradingSummary gradeSummary = riskGrader.gradeAll(jobId);
                log.info("job {} risk grading (no gray): {} total rows", job.getJobUuid(), gradeSummary.getTotalRows());

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("success", true);
                result.put("jobId", jobId);
                result.put("message", "没有未匹配行，仅执行交叉校验和风险分级");
                result.put("l0Hits", 0);
                result.put("l4Hits", 0);
                result.put("crossConflicts", crossSummary != null ? crossSummary.getWarnRows() + crossSummary.getFailRows() : 0);
                result.put("riskDistribution", buildRiskDistribution(gradeSummary));
                return objectMapper.writeValueAsString(result);
            }

            // ========== 阶段 1：Level 0 历史匹配 ==========
            Level0HistoryMatcher.HistoryMatchSummary l0Summary =
                historyMatcher.matchFromHistory(jobId, job.getCustomerCode());
            log.info("job {} L0 history: {} hits (cust={}, mpn={}, desc={}) out of {} gray",
                job.getJobUuid(), l0Summary.getMatchedByHistory(),
                l0Summary.getMatchedByCustNo(), l0Summary.getMatchedByMpn(),
                l0Summary.getMatchedByDesc(), l0Summary.getTotalGrayRows());

            // ========== 阶段 2：Level 4 参数匹配 ==========
            Level4ParamMatcher.ParamMatchSummary l4Summary = null;
            if (bomProperties.isEnableParamMatch()) {
                l4Summary = paramMatcher.matchFromParams(jobId, job);
                log.info("job {} L4 param: {} matched, {} yellow, {} orange out of {} gray",
                    job.getJobUuid(), l4Summary.getMatchedRows(),
                    l4Summary.getYellowRows(), l4Summary.getOrangeRows(),
                    l4Summary.getTotalGrayRows());
            }

            // ========== 阶段 3：交叉校验 ==========
            CrossValidator.CrossCheckSummary crossSummary = null;
            if (bomProperties.isEnableCrossCheck()) {
                crossSummary = crossValidator.crossCheck(jobId);
                log.info("job {} cross-check: {} checked, {} warn, {} fail",
                    job.getJobUuid(), crossSummary.getCheckedRows(),
                    crossSummary.getWarnRows(), crossSummary.getFailRows());
            }

            // ========== 阶段 4：风险分级 ==========
            RiskGrader.GradingSummary gradeSummary = riskGrader.gradeAll(jobId);
            log.info("job {} risk grading: {} total, GREEN={} YELLOW={} ORANGE={} RED={} GRAY={}",
                job.getJobUuid(), gradeSummary.getTotalRows(),
                gradeSummary.getGreenRows(), gradeSummary.getYellowRows(),
                gradeSummary.getOrangeRows(), gradeSummary.getRedRows(),
                gradeSummary.getGrayRows());

            // 更新 job 状态
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            // 返回结构化结果
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("totalGrayRows", l0Summary.getTotalGrayRows());
            result.put("l0Hits", l0Summary.getMatchedByHistory());
            result.put("l4Hits", l4Summary != null ? l4Summary.getMatchedRows() : 0);
            result.put("crossConflicts", crossSummary != null
                ? crossSummary.getWarnRows() + crossSummary.getFailRows() : 0);
            result.put("riskDistribution", buildRiskDistribution(gradeSummary));

            long totalRows = gradeSummary.getTotalRows();
            long finalMatched = gradeSummary.getGreenRows() + gradeSummary.getYellowRows();
            result.put("finalMatchedRows", finalMatched);
            result.put("finalUnmatchedRows", totalRows - finalMatched);
            result.put("enhancedMatchRate", totalRows == 0 ? "0%"
                : String.format("%.1f%%", finalMatched * 100.0 / totalRows));

            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("runAiEnhancement failed for job {}", job.getJobUuid(), e);
            return failureService.fail(job, "MATCHING_PARAM", JobFailureService.classify(e),
                "AI 增强失败: " + e.getMessage(), false);
        }
    }

    private Map<String, Integer> buildRiskDistribution(RiskGrader.GradingSummary summary) {
        Map<String, Integer> dist = new LinkedHashMap<>();
        dist.put("GREEN", summary.getGreenRows());
        dist.put("YELLOW", summary.getYellowRows());
        dist.put("ORANGE", summary.getOrangeRows());
        dist.put("RED", summary.getRedRows());
        dist.put("GRAY", summary.getGrayRows());
        return dist;
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
