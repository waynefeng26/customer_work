package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.service.JobFailureService;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.review.ReviewWorkbookExporter;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工具：生成审核工作簿（对应原 ASSEMBLING 中的审核部分 + REVIEW_READY 状态推进）。
 *
 * <p>内部确定性逻辑：加载所有结果行 → 排序 → 生成审核 Excel（POI）→ 上传 MinIO。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomReviewGenerationTool {

    private final ReviewWorkbookExporter reviewExporter;
    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final AttachmentFileStorage fileStorage;
    private final ObjectMapper objectMapper;
    private final JobFailureService failureService;

    @Tool(name = BomToolNames.GENERATE_REVIEW_WORKBOOK, description = "生成审核工作簿 Excel 文件。"
        + "内部完成：加载所有匹配结果行 → 按源文件行号排序 → 生成带颜色标注的审核 Excel "
        + "（BOM 明细 / 汇总 / 候选对照 / 转换日志 Sheet）→ 上传到 MinIO。"
        + "返回审核文件下载标识和汇总统计。"
        + "此工具在确定性匹配（和可选的 AI 增强）完成后调用。"
        + "若上次执行失败（任务状态 FAILED、failedStep=ASSEMBLING），问题排除后直接再次调用本工具即可续跑。")
    public String generateReviewWorkbook(
            @ToolParam(name = "jobId", description = "BOM 转换任务 ID") Long jobId) {

        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            return errorResult("任务不存在: " + jobId);
        }

        String preconditionError = failureService.enter(job, BomToolNames.GENERATE_REVIEW_WORKBOOK);
        if (preconditionError != null) {
            return errorResult(preconditionError);
        }

        try {
            // 统计结果行（ReviewWorkbookExporter 内部自行查询数据）
            long rowCount = resultMapper.selectCount(
                new LambdaQueryWrapper<BomMatchResultDO>()
                    .eq(BomMatchResultDO::getJobId, job.getId()));

            if (rowCount == 0) {
                return errorResult("没有匹配结果行，无法生成审核工作簿");
            }

            // 生成审核 Excel（内部查询 + 排序 + POI 渲染）
            byte[] excelBytes = reviewExporter.export(job.getId(), job.getJobUuid());

            // 上传到 MinIO（指定存储路径，不由 SPI 生成）
            String objectKey = "review/" + job.getJobUuid() + "_review.xlsx";
            fileStorage.storeAt(objectKey, excelBytes);

            // 更新 job 状态
            job.setStatus("REVIEW_READY");
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            // 统计风险分布
            var allRows = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                    .eq(BomMatchResultDO::getJobId, job.getId()));
            Map<String, Long> riskDistribution = new LinkedHashMap<>();
            long matchedCount = 0;
            for (BomMatchResultDO r : allRows) {
                riskDistribution.merge(r.getRiskLevel(), 1L, Long::sum);
                if (r.getMatchStatus() == 1) matchedCount++;
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("reviewFileKey", objectKey);
            result.put("totalRows", allRows.size());
            result.put("matchedRows", matchedCount);
            result.put("unmatchedRows", allRows.size() - matchedCount);
            result.put("matchRate", allRows.isEmpty() ? "0%"
                : String.format("%.1f%%", matchedCount * 100.0 / allRows.size()));
            result.put("riskDistribution", riskDistribution);
            result.put("currentStatus", "REVIEW_READY");
            result.put("message", "审核工作簿已生成，等待用户下载审核");

            log.info("job {} review workbook generated: {} rows, matchRate={}",
                job.getJobUuid(), allRows.size(),
                String.format("%.1f%%", matchedCount * 100.0 / allRows.size()));

            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("generateReviewWorkbook failed for job {}", job.getJobUuid(), e);
            return failureService.fail(job, "ASSEMBLING", JobFailureService.classify(e),
                "审核工作簿生成失败: " + e.getMessage(), false);
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
