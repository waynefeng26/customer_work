package com.richard.fyoung.bom.pipeline.steps;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.domain.entity.BomParamExtractionDO;
import com.richard.fyoung.bom.enhance.CrossValidator;
import com.richard.fyoung.bom.enhance.CrossValidator.CrossCheckSummary;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.mapper.BomParamExtractionMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CROSS_CHECK 步骤：对 GREEN 行执行参数反向验证。
 */
@Slf4j
@Component("crossCheckStepHandler")
@RequiredArgsConstructor
public class CrossCheckStepHandler implements StepHandler {

    private final CrossValidator crossValidator;
    private final BomProperties bomProperties;
    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final BomParamExtractionMapper extractionMapper;
    private final ObjectMapper objectMapper;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            if (!bomProperties.isEnableCrossCheck()) {
                log.info("job {} cross check disabled, skipping", job.getJobUuid());
                updateProgress(job, "SKIPPED", null);
                return StepResult.success("RISK_GRADING");
            }

            CrossCheckSummary summary = crossValidator.crossCheck(job.getId());
            updateProgress(job, "DONE", summary);

            log.info("job {} cross check done: checked={}, pass={}, warn={}, fail={}",
                    job.getJobUuid(), summary.getCheckedRows(),
                    summary.getPassRows(), summary.getWarnRows(), summary.getFailRows());

            return StepResult.success("RISK_GRADING");

        } catch (Exception e) {
            log.error("CROSS_CHECK step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("CROSS_CHECK failed: " + e.getMessage());
        }
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 清理 CROSS_CHECK 类型的 param_extraction
        extractionMapper.delete(new LambdaQueryWrapper<BomParamExtractionDO>()
                .eq(BomParamExtractionDO::getJobId, job.getId())
                .eq(BomParamExtractionDO::getPurpose, "CROSS_CHECK"));

        // 清理 bom_match_result 的交叉校验字段
        resultMapper.update(null, new LambdaUpdateWrapper<BomMatchResultDO>()
                .eq(BomMatchResultDO::getJobId, job.getId())
                .set(BomMatchResultDO::getCrossCheckStatus, null)
                .set(BomMatchResultDO::getCrossCheckDetail, null));
    }

    private void updateProgress(BomJobDO job, String status, CrossCheckSummary summary) {
        try {
            Map<String, Object> progress = readProgress(job);
            Map<String, Object> crossCheck = new LinkedHashMap<>();
            crossCheck.put("status", status);
            if (summary != null) {
                crossCheck.put("totalGreen", summary.getTotalGreenRows());
                crossCheck.put("checked", summary.getCheckedRows());
                crossCheck.put("pass", summary.getPassRows());
                crossCheck.put("warn", summary.getWarnRows());
                crossCheck.put("fail", summary.getFailRows());
                crossCheck.put("skipped", summary.getSkippedRows());
            }
            progress.put("crossCheck", crossCheck);
            job.setProgress(objectMapper.writeValueAsString(progress));
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
        } catch (Exception e) {
            log.warn("Failed to update progress for cross check", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readProgress(BomJobDO job) throws Exception {
        if (job.getProgress() == null || job.getProgress().isEmpty()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
    }
}
