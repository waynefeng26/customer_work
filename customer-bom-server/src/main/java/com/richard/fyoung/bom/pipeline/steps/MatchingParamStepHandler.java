package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.enhance.Level4ParamMatcher;
import com.richard.fyoung.bom.enhance.Level4ParamMatcher.ParamMatchSummary;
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
 * MATCHING_PARAM 步骤：第 4 级参数匹配。
 *
 * <p>对 GRAY 行执行 L4 分类 + 参数抽取 + 候选查询 + 评分。</p>
 */
@Slf4j
@Component("matchingParamStepHandler")
@RequiredArgsConstructor
public class MatchingParamStepHandler implements StepHandler {

    private final Level4ParamMatcher level4ParamMatcher;
    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            ParamMatchSummary summary = level4ParamMatcher.matchFromParams(
                    job.getId(), job);

            // 更新 progress
            Map<String, Object> progress = readJson(job.getProgress());
            progress.put("paramMatch", Map.of(
                    "totalGray", summary.getTotalGrayRows(),
                    "classified", summary.getClassifiedRows(),
                    "notComponent", summary.getNotComponentRows(),
                    "noProfile", summary.getNoProfileRows(),
                    "matched", summary.getMatchedRows(),
                    "yellow", summary.getYellowRows(),
                    "orange", summary.getOrangeRows(),
                    "remainGray", summary.getRemainGrayRows()
            ));
            job.setProgress(objectMapper.writeValueAsString(progress));

            // 更新 stats
            Map<String, Object> stats = readJson(job.getStats());
            stats.put("paramMatchedRows", summary.getMatchedRows());
            long previousYellow = stats.get("yellowRows") != null
                    ? ((Number) stats.get("yellowRows")).longValue() : 0;
            long previousOrange = stats.get("orangeRows") != null
                    ? ((Number) stats.get("orangeRows")).longValue() : 0;
            long previousGray = stats.get("grayRows") != null
                    ? ((Number) stats.get("grayRows")).longValue() : 0;
            stats.put("yellowRows", previousYellow + summary.getYellowRows());
            stats.put("orangeRows", previousOrange + summary.getOrangeRows());
            stats.put("grayRows", previousGray - summary.getMatchedRows());
            job.setStats(objectMapper.writeValueAsString(stats));

            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            log.info("job {} param match: {}/{} gray rows matched ({} yellow, {} orange)",
                    job.getJobUuid(), summary.getMatchedRows(), summary.getTotalGrayRows(),
                    summary.getYellowRows(), summary.getOrangeRows());

            return StepResult.success("ASSEMBLING");

        } catch (Exception e) {
            log.error("MATCHING_PARAM step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("MATCHING_PARAM failed: " + e.getMessage());
        }
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 幂等：param extraction 有 unique key (job_id, ext_row_id, purpose)
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJson(String json) throws Exception {
        if (json == null || json.isEmpty()) return new LinkedHashMap<>();
        return objectMapper.readValue(json, new TypeReference<>() {});
    }
}
