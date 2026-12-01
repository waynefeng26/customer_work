package com.richard.fyoung.bom.pipeline.steps;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.*;
import com.richard.fyoung.bom.domain.enums.FilePurpose;
import com.richard.fyoung.bom.enhance.HistorySettler;
import com.richard.fyoung.bom.mapper.*;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import com.richard.fyoung.bom.review.FinalBomExporter;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;

/**
 * REVIEW_PROCESSING 步骤：处理审核决策 → 历史沉淀 → 生成最终 BOM。
 */
@Slf4j
@Component("reviewProcessingStepHandler")
@RequiredArgsConstructor
public class ReviewProcessingStepHandler implements StepHandler {

    private final BomReviewMapper reviewMapper;
    private final BomReviewLineMapper reviewLineMapper;
    private final BomMatchResultMapper resultMapper;
    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final HistorySettler historySettler;
    private final FinalBomExporter finalBomExporter;
    private final AttachmentFileStorage fileStorage;
    private final ObjectMapper objectMapper;

    private static final Set<String> SPECIFY_LIKE = Set.of("SPECIFY", "PICK_2", "PICK_3");

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            BomReviewDO review = loadLatestReview(job.getId());
            if (review == null) {
                return StepResult.failed("未找到审核记录");
            }

            List<BomReviewLineDO> lines = reviewLineMapper.selectList(
                    new LambdaQueryWrapper<BomReviewLineDO>()
                            .eq(BomReviewLineDO::getReviewId, review.getId()));

            // 1. 应用审核决策到 bom_match_result
            int applied = applyDecisions(lines);
            log.info("Applied {} review decisions for job {}", applied, job.getJobUuid());

            // 2. 历史沉淀
            int settled = historySettler.settle(job, review, lines);
            log.info("Settled {} history entries for job {}", settled, job.getJobUuid());

            // 3. 生成最终 BOM Excel
            byte[] finalExcel = finalBomExporter.export(job.getId());
            BomFileDO finalFile = saveFile(finalExcel, job);
            job.setFinalFileId(finalFile.getId());

            // 4. 更新审核状态
            review.setStatus("ACCEPTED");
            try {
                Map<String, Object> summary = Map.of(
                        "applied", applied, "settled", settled, "lines", lines.size());
                review.setSummary(objectMapper.writeValueAsString(summary));
            } catch (Exception e) {
                review.setSummary("{}");
            }
            reviewMapper.updateById(review);

            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            return StepResult.success("COMPLETED");
        } catch (Exception e) {
            log.error("ReviewProcessing failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("审核处理失败: " + e.getMessage());
        }
    }

    private int applyDecisions(List<BomReviewLineDO> lines) {
        int count = 0;
        for (BomReviewLineDO line : lines) {
            if (line.getResultId() == null) continue;

            BomMatchResultDO result = resultMapper.selectById(line.getResultId());
            if (result == null) continue;

            result.setReviewDecision(line.getDecision());
            result.setReviewerComment(line.getComment());

            if ("CONFIRM".equals(line.getDecision())) {
                result.setFinalMaterialCode(result.getMaterialCode());
            } else if (SPECIFY_LIKE.contains(line.getDecision())) {
                result.setFinalMaterialCode(
                        line.getSpecifiedCode() != null ? line.getSpecifiedCode() : result.getMaterialCode());
            } else if ("REJECT".equals(line.getDecision())) {
                result.setFinalMaterialCode(null);
            }

            resultMapper.updateById(result);
            count++;
        }
        return count;
    }

    private BomReviewDO loadLatestReview(Long jobId) {
        List<BomReviewDO> reviews = reviewMapper.selectList(
                new LambdaQueryWrapper<BomReviewDO>()
                        .eq(BomReviewDO::getJobId, jobId)
                        .eq(BomReviewDO::getStatus, "PROCESSING")
                        .orderByDesc(BomReviewDO::getCreatedAt));
        return reviews.isEmpty() ? null : reviews.get(0);
    }

    private BomFileDO saveFile(byte[] data, BomJobDO job) {
        try {
            String fileUuid = UUID.randomUUID().toString();
            String storagePath = fileStorage.store(data, fileUuid, "xlsx");

            BomFileDO file = new BomFileDO();
            file.setTenantId(job.getTenantId());
            file.setFileUuid(fileUuid);
            file.setPurpose(FilePurpose.FINAL_EXPORT.name());
            file.setOriginalName("final_" + job.getJobUuid() + ".xlsx");
            file.setStoragePath(storagePath);
            file.setSizeBytes((long) data.length);
            file.setSha256("");
            file.setUploadedBy("system");
            file.setCreatedAt(LocalDateTime.now());
            fileMapper.insert(file);
            return file;
        } catch (IOException e) {
            throw new RuntimeException("Failed to save final BOM file", e);
        }
    }
}
