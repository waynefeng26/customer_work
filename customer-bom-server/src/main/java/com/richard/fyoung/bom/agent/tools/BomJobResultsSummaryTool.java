package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 查询 BOM 任务的匹配结果摘要。
 *
 * <p>Agent 可以在匹配完成后调用此工具获取结果统计，
 * 向用户汇报总行数、各风险等级分布、匹配率等关键指标。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomJobResultsSummaryTool {

    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final ObjectMapper objectMapper;

    @Tool(name = BomToolNames.GET_JOB_RESULTS_SUMMARY, description = "获取 BOM 转换任务的匹配结果摘要统计。"
        + "返回总行数、已匹配数、未匹配数、匹配率、各风险等级分布。"
        + "此工具在确定性匹配或 AI 增强完成后调用。")
    public String getJobResultsSummary(
            @ToolParam(name = "jobId", description = "BOM 转换任务 ID") Long jobId) {

        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            return errorResult("任务不存在: " + jobId);
        }

        try {
            List<BomMatchResultDO> allRows = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                    .eq(BomMatchResultDO::getJobId, job.getId()));

            if (allRows.isEmpty()) {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("success", true);
                result.put("jobId", jobId);
                result.put("totalRows", 0);
                result.put("message", "暂无匹配结果");
                return objectMapper.writeValueAsString(result);
            }

            long matchedCount = allRows.stream().filter(r -> r.getMatchStatus() == 1).count();
            long unmatchedCount = allRows.size() - matchedCount;

            Map<String, Long> riskDistribution = allRows.stream()
                .collect(Collectors.groupingBy(
                    r -> r.getRiskLevel() != null ? r.getRiskLevel() : "UNKNOWN",
                    LinkedHashMap::new,
                    Collectors.counting()));

            Map<String, Long> sourceDistribution = allRows.stream()
                .filter(r -> r.getSource() != null)
                .collect(Collectors.groupingBy(
                    BomMatchResultDO::getSource,
                    LinkedHashMap::new,
                    Collectors.counting()));

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("jobUuid", job.getJobUuid());
            result.put("currentStatus", job.getStatus());
            result.put("totalRows", allRows.size());
            result.put("matchedRows", matchedCount);
            result.put("unmatchedRows", unmatchedCount);
            result.put("matchRate", String.format("%.1f%%", matchedCount * 100.0 / allRows.size()));
            result.put("riskDistribution", riskDistribution);
            if (!sourceDistribution.isEmpty()) {
                result.put("sourceDistribution", sourceDistribution);
            }

            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("getJobResultsSummary failed for job {}", jobId, e);
            return errorResult("查询结果摘要失败: " + e.getMessage());
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
