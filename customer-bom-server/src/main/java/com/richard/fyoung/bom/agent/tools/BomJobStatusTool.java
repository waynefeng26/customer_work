package com.richard.fyoung.bom.agent.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.service.JobFailureService;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 查询 BOM 转换任务状态。
 *
 * <p>Agent 在对话中可以随时查询任务进展。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomJobStatusTool {

    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    @Tool(name = BomToolNames.GET_JOB_STATUS, description = "查询 BOM 转换任务的当前状态。"
        + "返回任务状态、进度信息、统计数据。可在任何时候调用以了解任务进展。")
    public String getJobStatus(
            @ToolParam(name = "jobId", description = "BOM 转换任务 ID") Long jobId) {

        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            return errorResult("任务不存在: " + jobId);
        }

        try {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("jobUuid", job.getJobUuid());
            result.put("status", job.getStatus());
            result.put("customerCode", job.getCustomerCode());
            result.put("projectNo", job.getProjectNo());
            result.put("bomType", job.getBomType());
            result.put("createdAt", job.getCreatedAt() != null ? job.getCreatedAt().toString() : null);
            result.put("updatedAt", job.getUpdatedAt() != null ? job.getUpdatedAt().toString() : null);

            if (job.getErrorMessage() != null) {
                result.put("errorMessage", job.getErrorMessage());
            }
            if ("FAILED".equals(job.getStatus())) {
                boolean retryable = JobFailureService.isRetryable(job);
                result.put("failedStep", job.getFailedStep());
                result.put("errorKind", job.getErrorKind());
                result.put("retryCount", job.getRetryCount() == null ? 0 : job.getRetryCount());
                result.put("retryable", retryable);
                String tool = BomJobSteps.byFailedStep(job.getFailedStep())
                    .map(BomJobSteps.Step::toolName).orElse(null);
                result.put("nextAction", retryable && tool != null
                    ? "任务失败于【" + job.getFailedStep() + "】，问题排除后直接调用 " + tool
                        + "(jobId) 续跑；不要新建任务，也不要让用户重新上传文件。"
                    : "该任务无法续跑，请向用户说明原因（见 errorMessage）并建议新建任务。");
            }
            if (job.getProgress() != null && !"{}".equals(job.getProgress())) {
                result.put("progress", objectMapper.readValue(job.getProgress(), Map.class));
            }
            if (job.getStats() != null && !"{}".equals(job.getStats())) {
                result.put("stats", objectMapper.readValue(job.getStats(), Map.class));
            }

            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("getJobStatus failed for job {}", jobId, e);
            return errorResult("查询状态失败: " + e.getMessage());
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
