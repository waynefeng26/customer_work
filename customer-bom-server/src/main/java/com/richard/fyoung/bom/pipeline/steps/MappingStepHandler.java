package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * MAPPING 步骤：列映射处理。
 * <p>P2 增强：
 * <ul>
 *   <li>检查 job 是否已预填 columnMapping（PARSING 阶段推断）</li>
 *   <li>PROFILE 来源且 autoConfirm=true → 直接 success，跳过用户确认</li>
 *   <li>AI 来源且 confidence ≥ 0.9 且对应 profile autoConfirm → 直接 success</li>
 *   <li>其他情况 → waitUser 等待人工确认</li>
 * </ul>
 * </p>
 */
@Slf4j
@Component("mappingStepHandler")
@RequiredArgsConstructor
public class MappingStepHandler implements StepHandler {

    private final ObjectMapper objectMapper;
    private final BomColumnProfileMapper profileMapper;

    private static final double AUTO_CONFIRM_THRESHOLD = 0.9;

    @Override
    public StepResult execute(BomJobDO job) {
        log.info("job {} mapping step: columnMapping={}", job.getJobUuid(),
            job.getColumnMapping() != null ? "pre-filled" : "empty");

        if (job.getColumnMapping() == null || job.getColumnMapping().isBlank()) {
            return StepResult.waitUser("MAPPING_PENDING");
        }

        // 解析 progress 中的映射元信息
        ColumnMappingResult.MappingSource source = extractSource(job);
        double confidence = extractConfidence(job);

        if (source == null) {
            return StepResult.waitUser("MAPPING_PENDING");
        }

        // 路径 A: 标准模板精确匹配，确定性映射，无需用户确认
        if (source == ColumnMappingResult.MappingSource.STANDARD_TEMPLATE
                && confidence >= AUTO_CONFIRM_THRESHOLD) {
            log.info("job {} auto-confirm: source=STANDARD_TEMPLATE, confidence={}", job.getJobUuid(), confidence);
            return StepResult.success("MAPPING");
        }

        // 路径 B: PROFILE 来源，检查 autoConfirm
        if (source == ColumnMappingResult.MappingSource.PROFILE) {
            if (confidence >= AUTO_CONFIRM_THRESHOLD && shouldAutoConfirm(job)) {
                log.info("job {} auto-confirm: source=PROFILE, confidence={}", job.getJobUuid(), confidence);
                return StepResult.success("MAPPING");
            }
        }

        // 路径 C: AI 来源，高置信度 + autoConfirm
        if (source == ColumnMappingResult.MappingSource.AI) {
            if (confidence >= AUTO_CONFIRM_THRESHOLD && shouldAutoConfirm(job)) {
                log.info("job {} auto-confirm: source=AI, confidence={}", job.getJobUuid(), confidence);
                return StepResult.success("MAPPING");
            }
        }

        log.info("job {} needs user confirmation: source={}, confidence={}",
            job.getJobUuid(), source, confidence);
        return StepResult.waitUser("MAPPING_PENDING");
    }

    private ColumnMappingResult.MappingSource extractSource(BomJobDO job) {
        try {
            if (job.getProgress() == null) return null;
            Map<String, Object> progress = objectMapper.readValue(
                job.getProgress(), new TypeReference<>() {});
            @SuppressWarnings("unchecked")
            Map<String, Object> colInfo = (Map<String, Object>) progress.get("columnMapping");
            if (colInfo == null) return null;
            String sourceStr = (String) colInfo.get("source");
            return sourceStr != null ? ColumnMappingResult.MappingSource.valueOf(sourceStr) : null;
        } catch (Exception e) {
            log.debug("Cannot extract mapping source from progress", e);
            return null;
        }
    }

    private double extractConfidence(BomJobDO job) {
        try {
            if (job.getProgress() == null) return 0.0;
            Map<String, Object> progress = objectMapper.readValue(
                job.getProgress(), new TypeReference<>() {});
            @SuppressWarnings("unchecked")
            Map<String, Object> colInfo = (Map<String, Object>) progress.get("columnMapping");
            if (colInfo == null) return 0.0;
            Number conf = (Number) colInfo.get("confidence");
            return conf != null ? conf.doubleValue() : 0.0;
        } catch (Exception e) {
            return 0.0;
        }
    }

    /**
     * 检查是否可以自动确认：当前客户是否有 autoConfirm=true 的模板。
     */
    private boolean shouldAutoConfirm(BomJobDO job) {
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
}
