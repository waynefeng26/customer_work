package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.enums.ErrorKind;
import com.richard.fyoung.bom.service.JobFailureService;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 复合工具：文件解析 + 列映射推断（对应原 PARSING + MAPPING 两个步骤）。
 *
 * <p>将原 {@code ParsingStepHandler} 和 {@code MappingStepHandler} 的逻辑
 * 合并为一次工具调用。LLM 一次调用拿到结果，减少推理轮次。</p>
 *
 * <p>内部确定性逻辑：读取 Excel → 解析 sheet/表头候选 → 模板匹配或 AI 推断列映射。
 * 返回结构化事实供主 Agent 做分叉决策（自动确认 vs 等待用户）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomFileParsingTool {

    /** 自动确认的置信度下限，与 MappingStepHandler 保持一致 */
    private static final double AUTO_CONFIRM_THRESHOLD = 0.9;

    private static final String PARSE_FAILED_STEP = "PARSING";

    private final ExcelConvertService excelConvertService;
    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final BomColumnProfileMapper profileMapper;
    private final ObjectMapper objectMapper;
    private final AttachmentFileStorage fileStorage;
    private final JobFailureService failureService;

    @Tool(name = BomToolNames.PARSE_BOM_FILE, description = "解析客户上传的 BOM Excel 文件并推断列映射。"
        + "内部完成：读取 Excel → 解析 sheet 和表头候选 → 推断列映射（标准模板精确匹配 / 客户历史模板 / AI 推断）。"
        + "返回解析结果和映射推断结果，包含映射来源、置信度、是否可自动确认。")
    public String parseBomFile(
            @ToolParam(name = "jobId", description = "BOM 转换任务 ID") Long jobId) {

        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            return errorResult("任务不存在: " + jobId);
        }

        String preconditionError = failureService.enter(job, BomToolNames.PARSE_BOM_FILE);
        if (preconditionError != null) {
            return errorResult(preconditionError);
        }

        try {
            BomFileDO file = fileMapper.selectById(job.getSourceFileId());
            if (file == null) {
                return failureService.fail(job, PARSE_FAILED_STEP, ErrorKind.FATAL, "源文件记录不存在", false);
            }

            byte[] fileBytes = fileStorage.read(file.getStoragePath());
            ExcelParseResult parseResult = excelConvertService.parseHeaders(
                new ByteArrayInputStream(fileBytes), file.getOriginalName());

            int sheetIndex = 0;
            int headerRow = 0;
            if (parseResult.getHeaderCandidates() != null && !parseResult.getHeaderCandidates().isEmpty()) {
                var bestHeader = parseResult.getHeaderCandidates().stream()
                    .max((a, b) -> Double.compare(a.getConfidence(), b.getConfidence()))
                    .orElse(parseResult.getHeaderCandidates().get(0));
                sheetIndex = bestHeader.getSheetIndex();
                headerRow = bestHeader.getHeaderRow();
            }

            ColumnMappingResult mappingResult = excelConvertService.inferColumnMapping(
                job.getCustomerCode(), parseResult);

            // 更新 job
            job.setSheetName(parseResult.getSheets().isEmpty() ? null
                : parseResult.getSheets().get(sheetIndex).getName());
            job.setHeaderRow(headerRow);
            job.setDataStartRow(headerRow + 1);
            if (mappingResult.getConfidence() > 0.5 && mappingResult.getMapping() != null) {
                job.setColumnMapping(objectMapper.writeValueAsString(mappingResult.getMapping()));
                if (mappingResult.getProfileId() != null) {
                    job.setProfileId(mappingResult.getProfileId());
                }
            }
            // 映射元信息 + sheet/表头候选落库：供 GET /mapping 展示与用户确认
            job.setProgress(buildProgressJson(parseResult, mappingResult));

            boolean autoConfirm = canAutoConfirm(job, mappingResult)
                && job.getColumnMapping() != null;
            // 可自动确认时不进入 MAPPING_PENDING（该状态意味着"等待用户操作"），
            // 直接置为 MAPPING（映射已就绪），由 run_deterministic_match 接着推进
            String nextStatus = autoConfirm ? "MAPPING" : "MAPPING_PENDING";
            job.setStatus(nextStatus);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            // 构建结构化结果——主 Agent 据此做分叉决策
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("sheetName", job.getSheetName());
            result.put("headerRow", headerRow);
            result.put("sheetCount", parseResult.getSheets().size());
            result.put("mappingSource", mappingResult.getSource().name());
            result.put("mappingConfidence", mappingResult.getConfidence());
            result.put("mappedColumnCount", mappingResult.getMapping() != null
                ? mappingResult.getMapping().size() : 0);
            result.put("autoConfirm", autoConfirm);

            if (mappingResult.getUnmappedColumns() != null
                    && !mappingResult.getUnmappedColumns().isEmpty()) {
                result.put("unmappedColumns", mappingResult.getUnmappedColumns());
            }
            // 可自动确认（含标准模板精确匹配的多余列）即无需用户复核
            result.put("needsUserReview", !autoConfirm);
            result.put("nextAction", autoConfirm
                ? "列映射已自动确认，立即调用 run_deterministic_match 继续步骤 2，不要等待用户"
                : "系统将弹出列映射编辑器，等待用户确认映射后继续");

            result.put("currentStatus", nextStatus);

            // autoConfirm=false 时标记需要表单，中间件据此触发 TOOL_SUSPENDED 弹出列映射编辑器
            if (!autoConfirm) {
                result.put("__formRequired", true);
                result.put("formType", "bom_mapping_confirmation");
                result.put("jobUuid", job.getJobUuid());
            }

            log.info("job {} parsed: sheet={}, mapping source={}, confidence={}, autoConfirm={}",
                job.getJobUuid(), job.getSheetName(), mappingResult.getSource(),
                mappingResult.getConfidence(), autoConfirm);

            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("parseBomFile failed for job {}", job.getJobUuid(), e);
            return failureService.fail(job, PARSE_FAILED_STEP, JobFailureService.classify(e),
                "文件解析失败: " + e.getMessage(), false);
        }
    }

    private String buildProgressJson(ExcelParseResult parseResult, ColumnMappingResult mappingResult)
            throws Exception {
        Map<String, Object> progress = new LinkedHashMap<>();
        progress.put("step", "MAPPING");
        progress.put("sheets", parseResult.getSheets());
        progress.put("headerCandidates", parseResult.getHeaderCandidates());
        Map<String, Object> colMeta = new LinkedHashMap<>();
        colMeta.put("source", mappingResult.getSource().name());
        colMeta.put("confidence", mappingResult.getConfidence());
        if (mappingResult.getHeaderSignature() != null) {
            colMeta.put("headerSignature", mappingResult.getHeaderSignature());
        }
        if (mappingResult.getProfileId() != null) {
            colMeta.put("profileId", mappingResult.getProfileId());
        }
        if (mappingResult.getUnmappedColumns() != null
                && !mappingResult.getUnmappedColumns().isEmpty()) {
            colMeta.put("unmappedColumns", mappingResult.getUnmappedColumns());
        }
        progress.put("columnMapping", colMeta);
        return objectMapper.writeValueAsString(progress);
    }

    /**
     * 是否可自动确认列映射：
     * <ul>
     *   <li>标准模板精确匹配（STANDARD_TEMPLATE）：确定性映射，置信度 >= 0.9 即自动确认</li>
     *   <li>历史模板（PROFILE）或 AI：置信度 >= 0.9，且该客户存在 autoConfirm=true 的模板
     *       （与原 MappingStepHandler 判定一致）</li>
     * </ul>
     */
    private boolean canAutoConfirm(BomJobDO job, ColumnMappingResult mappingResult) {
        ColumnMappingResult.MappingSource source = mappingResult.getSource();
        if (source == ColumnMappingResult.MappingSource.STANDARD_TEMPLATE) {
            return mappingResult.getConfidence() >= AUTO_CONFIRM_THRESHOLD;
        }
        if (source != ColumnMappingResult.MappingSource.PROFILE
                && source != ColumnMappingResult.MappingSource.AI) {
            return false;
        }
        if (mappingResult.getConfidence() < AUTO_CONFIRM_THRESHOLD) {
            return false;
        }
        try {
            Long count = profileMapper.selectCount(
                new LambdaQueryWrapper<BomColumnProfileDO>()
                    .eq(BomColumnProfileDO::getCustomerCode, job.getCustomerCode())
                    .eq(BomColumnProfileDO::getAutoConfirm, true));
            return count != null && count > 0;
        } catch (Exception e) {
            log.warn("Failed to check autoConfirm for customer {}", job.getCustomerCode(), e);
            return false;
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
