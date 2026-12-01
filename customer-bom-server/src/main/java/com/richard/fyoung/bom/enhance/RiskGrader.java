package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.domain.enums.ReasonCode;
import com.richard.fyoung.bom.domain.enums.RiskLevel;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 统一风险分级引擎。
 * <p>收敛各步骤散落的 riskLevel 判定为统一引擎。
 * 读取每行的 reason_codes + cross_check_status，计算最终 risk_level。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RiskGrader {

    private final BomMatchResultMapper resultMapper;
    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    /**
     * 对 job 所有结果行执行统一风险分级。
     */
    public GradingSummary gradeAll(Long jobId) {
        GradingSummary summary = new GradingSummary();

        List<BomMatchResultDO> allResults = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                        .eq(BomMatchResultDO::getJobId, jobId));

        summary.setTotalRows(allResults.size());

        for (BomMatchResultDO result : allResults) {
            List<ReasonCode> reasons = parseReasonCodes(result.getReasonCodes());
            String crossCheckStatus = result.getCrossCheckStatus();

            RiskLevel computed = computeRisk(reasons, crossCheckStatus);
            result.setRiskLevel(computed.name());
            resultMapper.updateById(result);

            switch (computed) {
                case GREEN -> summary.setGreenRows(summary.getGreenRows() + 1);
                case YELLOW -> summary.setYellowRows(summary.getYellowRows() + 1);
                case ORANGE -> summary.setOrangeRows(summary.getOrangeRows() + 1);
                case RED -> summary.setRedRows(summary.getRedRows() + 1);
                case GRAY -> summary.setGrayRows(summary.getGrayRows() + 1);
            }
        }

        // 更新 job.stats
        updateJobStats(jobId, summary);

        log.info("Risk grading for job: total={}, green={}, yellow={}, orange={}, red={}, gray={}",
                summary.getTotalRows(), summary.getGreenRows(), summary.getYellowRows(),
                summary.getOrangeRows(), summary.getRedRows(), summary.getGrayRows());

        return summary;
    }

    /**
     * 单行风险分级（纯函数，可单元测试）。
     * <p>规则：</p>
     * <ol>
     *   <li>交叉校验 FAIL → RED</li>
     *   <li>交叉校验 WARN + 任意 ORANGE 原因 → RED</li>
     *   <li>取所有 reason_codes 的 defaultRisk 最严重级别</li>
     *   <li>交叉校验 WARN（无 ORANGE 叠加）→ ORANGE</li>
     * </ol>
     */
    public RiskLevel computeRisk(List<ReasonCode> reasons, String crossCheckStatus) {
        // Rule 1: 交叉校验 FAIL → RED
        if ("FAIL".equals(crossCheckStatus)) {
            return RiskLevel.RED;
        }

        // 收集所有 reason 的默认风险级别
        RiskLevel worstFromReasons = RiskLevel.GREEN;
        boolean hasOrangeReason = false;

        for (ReasonCode rc : reasons) {
            RiskLevel rcRisk = rc.getDefaultRisk();
            if (rcRisk == RiskLevel.GRAY) {
                return RiskLevel.GRAY; // GRAY 表示未匹配
            }
            if (rcRisk.getSeverity() > worstFromReasons.getSeverity()) {
                worstFromReasons = rcRisk;
            }
            if (rcRisk == RiskLevel.ORANGE) {
                hasOrangeReason = true;
            }
        }

        // Rule 2: 交叉校验 WARN + 任意 ORANGE 原因 → RED
        if ("WARN".equals(crossCheckStatus) && hasOrangeReason) {
            return RiskLevel.RED;
        }

        // Rule 3: 交叉校验 WARN（无 ORANGE 叠加）→ 至少 ORANGE
        if ("WARN".equals(crossCheckStatus)) {
            if (worstFromReasons.getSeverity() < RiskLevel.ORANGE.getSeverity()) {
                return RiskLevel.ORANGE;
            }
        }

        return worstFromReasons;
    }

    private List<ReasonCode> parseReasonCodes(String reasonCodesJson) {
        if (reasonCodesJson == null || reasonCodesJson.isBlank()) return List.of();
        try {
            List<String> codes = objectMapper.readValue(reasonCodesJson, new TypeReference<>() {});
            List<ReasonCode> result = new ArrayList<>();
            for (String code : codes) {
                ReasonCode rc = ReasonCode.fromCode(code);
                if (rc != null) {
                    result.add(rc);
                }
            }
            return result;
        } catch (Exception e) {
            return List.of();
        }
    }

    private void updateJobStats(Long jobId, GradingSummary summary) {
        try {
            BomJobDO job = jobMapper.selectById(jobId);
            if (job == null) return;

            Map<String, Object> stats;
            if (job.getStats() != null && !job.getStats().isBlank()) {
                stats = objectMapper.readValue(job.getStats(), new TypeReference<>() {});
            } else {
                stats = new LinkedHashMap<>();
            }

            stats.put("riskGreen", summary.getGreenRows());
            stats.put("riskYellow", summary.getYellowRows());
            stats.put("riskOrange", summary.getOrangeRows());
            stats.put("riskRed", summary.getRedRows());
            stats.put("riskGray", summary.getGrayRows());

            job.setStats(objectMapper.writeValueAsString(stats));
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
        } catch (Exception e) {
            log.warn("Failed to update job stats for risk grading", e);
        }
    }

    @Data
    public static class GradingSummary {
        private int totalRows;
        private int greenRows;
        private int yellowRows;
        private int orangeRows;
        private int redRows;
        private int grayRows;
    }
}
