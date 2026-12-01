package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.enhance.RiskGrader;
import com.richard.fyoung.bom.enhance.RiskGrader.GradingSummary;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RISK_GRADING 步骤：统一风险分级。
 */
@Slf4j
@Component("riskGradingStepHandler")
@RequiredArgsConstructor
public class RiskGradingStepHandler implements StepHandler {

    private final RiskGrader riskGrader;
    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            GradingSummary summary = riskGrader.gradeAll(job.getId());

            updateProgress(job, summary);

            log.info("job {} risk grading done: green={}, yellow={}, orange={}, red={}, gray={}",
                    job.getJobUuid(), summary.getGreenRows(), summary.getYellowRows(),
                    summary.getOrangeRows(), summary.getRedRows(), summary.getGrayRows());

            return StepResult.success("REVIEW_READY");

        } catch (Exception e) {
            log.error("RISK_GRADING step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("RISK_GRADING failed: " + e.getMessage());
        }
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 风险分级是覆盖写，无需特殊清理
    }

    private void updateProgress(BomJobDO job, GradingSummary summary) {
        try {
            Map<String, Object> progress = readProgress(job);
            Map<String, Object> grading = new LinkedHashMap<>();
            grading.put("total", summary.getTotalRows());
            grading.put("green", summary.getGreenRows());
            grading.put("yellow", summary.getYellowRows());
            grading.put("orange", summary.getOrangeRows());
            grading.put("red", summary.getRedRows());
            grading.put("gray", summary.getGrayRows());
            progress.put("riskGrading", grading);
            job.setProgress(objectMapper.writeValueAsString(progress));
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
        } catch (Exception e) {
            log.warn("Failed to update progress for risk grading", e);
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
