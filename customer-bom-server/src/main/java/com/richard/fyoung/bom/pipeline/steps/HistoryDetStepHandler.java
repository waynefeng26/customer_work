package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.enhance.Level0HistoryMatcher;
import com.richard.fyoung.bom.enhance.Level0HistoryMatcher.HistoryMatchSummary;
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
 * HISTORY_DET 步骤：Level 0 历史确认复用。
 * <p>在 ASSEMBLING 之后、REVIEW_READY 之前执行。
 * 对 GRAY 行查询 {@code bom_match_history}，命中则升级为 GREEN（精确匹配）或 YELLOW（描述匹配）。</p>
 */
@Slf4j
@Component("historyDetStepHandler")
@RequiredArgsConstructor
public class HistoryDetStepHandler implements StepHandler {

    private final Level0HistoryMatcher level0HistoryMatcher;
    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            HistoryMatchSummary summary = level0HistoryMatcher.matchFromHistory(
                job.getId(), job.getCustomerCode());

            // 更新 progress
            Map<String, Object> progress = readProgress(job);
            Map<String, Object> historyInfo = new LinkedHashMap<>();
            historyInfo.put("totalGray", summary.getTotalGrayRows());
            historyInfo.put("matched", summary.getMatchedByHistory());
            historyInfo.put("byCustNo", summary.getMatchedByCustNo());
            historyInfo.put("byMpn", summary.getMatchedByMpn());
            historyInfo.put("byDesc", summary.getMatchedByDesc());
            historyInfo.put("yellowRows", summary.getMatchedByDesc());
            progress.put("historyMatch", historyInfo);
            job.setProgress(objectMapper.writeValueAsString(progress));

            // 更新 stats
            Map<String, Object> stats = readStats(job);
            int greenInc = summary.getMatchedByCustNo() + summary.getMatchedByMpn();
            int yellowInc = summary.getMatchedByDesc();
            stats.put("historyMatchedRows", summary.getMatchedByHistory());
            stats.put("historyYellowRows", yellowInc);
            long previousGray = stats.get("grayRows") != null
                ? ((Number) stats.get("grayRows")).longValue() : 0;
            stats.put("grayRows", previousGray - summary.getMatchedByHistory());
            stats.put("greenRows",
                ((Number) stats.getOrDefault("greenRows", 0L)).longValue() + greenInc);
            stats.put("yellowRows",
                ((Number) stats.getOrDefault("yellowRows", 0L)).longValue() + yellowInc);
            job.setStats(objectMapper.writeValueAsString(stats));

            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            log.info("job {} history match: {}/{} gray rows matched (green={}, yellow={})",
                job.getJobUuid(), summary.getMatchedByHistory(), summary.getTotalGrayRows(),
                greenInc, yellowInc);

            return StepResult.success("REVIEW_READY");

        } catch (Exception e) {
            log.error("HISTORY_DET step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("HISTORY_DET failed: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readProgress(BomJobDO job) throws Exception {
        if (job.getProgress() == null || job.getProgress().isEmpty()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readStats(BomJobDO job) throws Exception {
        if (job.getStats() == null || job.getStats().isEmpty()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(job.getStats(), new TypeReference<>() {});
    }
}
