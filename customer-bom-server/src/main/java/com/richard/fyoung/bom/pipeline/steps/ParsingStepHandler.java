package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PARSING 步骤：Agent 自建格式转换。
 *
 * <p>编排器视角（V3 对齐真实接口）：
 * 1. 从 MinIO 读取客户原始 Excel
 * 2. ExcelConvertService.parseHeaders() → 获取 sheet 信息 + 候选表头
 * 3. ExcelConvertService.inferColumnMapping() → 推断列映射（profile/AI）
 * 4. 结果写入 bom_job → 进入 MAPPING → MAPPING_PENDING 等待用户确认
 * （用户确认后，由 MappingService 调用 convert + createCustomerBom，详见 Task 7）</p>
 */
@Slf4j
@Component("parsingStepHandler")
@RequiredArgsConstructor
public class ParsingStepHandler implements StepHandler {

    private final ExcelConvertService excelConvertService;
    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final ObjectMapper objectMapper;
    private final AttachmentFileStorage fileStorage;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            // 1. 读取源文件
            BomFileDO file = fileMapper.selectById(job.getSourceFileId());
            if (file == null) return StepResult.failed("源文件记录不存在");

            // 从 MinIO 读取文件
            byte[] fileBytes = fileStorage.read(file.getStoragePath());
            InputStream excelStream = new ByteArrayInputStream(fileBytes);

            // 2. 解析列头
            ExcelParseResult parseResult = excelConvertService.parseHeaders(
                excelStream, file.getOriginalName());

            // 3. 自动选择最优 sheet 和表头行
            int sheetIndex = 0;
            int headerRow = 0;
            if (parseResult.getHeaderCandidates() != null && !parseResult.getHeaderCandidates().isEmpty()) {
                var bestHeader = parseResult.getHeaderCandidates().stream()
                    .max((a, b) -> Double.compare(a.getConfidence(), b.getConfidence()))
                    .orElse(parseResult.getHeaderCandidates().get(0));
                sheetIndex = bestHeader.getSheetIndex();
                headerRow = bestHeader.getHeaderRow();
            }

            // 4. 推断列映射
            ColumnMappingResult mappingResult = excelConvertService.inferColumnMapping(
                job.getCustomerCode(), parseResult);

            // 5. 写入 job
            job.setSheetName(parseResult.getSheets().isEmpty() ? null
                : parseResult.getSheets().get(sheetIndex).getName());
            job.setHeaderRow(headerRow);
            job.setDataStartRow(headerRow + 1);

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
            job.setProgress(objectMapper.writeValueAsString(progress));

            // 如果映射来源为 PROFILE 且置信度高，或 AI 推断成功，预填列映射
            if (mappingResult.getConfidence() > 0.5 && mappingResult.getMapping() != null
                    && !mappingResult.getMapping().isEmpty()) {
                job.setColumnMapping(objectMapper.writeValueAsString(mappingResult.getMapping()));
                if (mappingResult.getProfileId() != null) {
                    job.setProfileId(mappingResult.getProfileId());
                }
                log.info("job {} column mapping inferred: source={}, confidence={}, mappedCols={}",
                    job.getJobUuid(), mappingResult.getSource(),
                    mappingResult.getConfidence(), mappingResult.getMapping().size());
            } else {
                log.info("job {} low confidence mapping ({}), need user confirmation",
                    job.getJobUuid(), mappingResult.getConfidence());
            }

            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            // 6. 转为 MAPPING（Worker 自动推进到 MappingStepHandler）
            return StepResult.success("MAPPING");

        } catch (Exception e) {
            log.error("PARSING step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("PARSING failed: " + e.getMessage());
        }
    }
}
