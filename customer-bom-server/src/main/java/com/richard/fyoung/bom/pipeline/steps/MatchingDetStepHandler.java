package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.dto.BomStatusResponse;
import com.richard.fyoung.bom.client.dto.EarlyBomPageResponse;
import com.richard.fyoung.bom.client.dto.EarlyBomQuery;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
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
 * MATCHING_DET 步骤：轮询匹配服务状态 + 拉取结果统计。
 *
 * <p>V3 编排器逻辑：
 * 前置：匹配服务已由 MappingService.confirmMapping() 通过 createCustomerBom() 触发
 * 1. 从 job 中读取 bomId（extJobId）
 * 2. 轮询 BomServiceClient.getConvertStatus(bomId) → transformHrtBom: 0=完成, 1=转换中, 2=失败
 * 3. 完成后从 BomStatusResponse 获取 importNo
 * 4. BomServiceClient.getEarlyBomList({ custNo, importNo }) → 拉取统计
 * 5. 更新 job 统计 → ASSEMBLING</p>
 *
 * <p>超时：轮询间隔 3 秒，最多 200 次（约 10 分钟）。</p>
 */
@Slf4j
@Component("matchingDetStepHandler")
@RequiredArgsConstructor
public class MatchingDetStepHandler implements StepHandler {

    private final BomServiceClient bomServiceClient;
    private final BomJobMapper jobMapper;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    private static final int POLL_INTERVAL_MS = 3000;
    private static final int MAX_POLLS = 200;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            String bomId = job.getExtJobId();
            if (bomId == null || bomId.isBlank()) {
                return StepResult.failed("extJobId (bomId) 为空，匹配服务未触发？");
            }

            // 1. 轮询等待匹配完成
            log.info("job {} polling matching status for bomId={}...", job.getJobUuid(), bomId);
            BomStatusResponse statusResp = null;
            for (int i = 0; i < MAX_POLLS; i++) {
                Thread.sleep(POLL_INTERVAL_MS);

                statusResp = bomServiceClient.getConvertStatus(bomId);
                int transformHrtBom = statusResp.getTransformHrtBom() != null ? statusResp.getTransformHrtBom() : 1;

                // 更新进度
                Map<String, Object> progress = readProgress(job);
                progress.put("transformHrtBom", transformHrtBom);
                progress.put("pollCount", i + 1);
                job.setProgress(objectMapper.writeValueAsString(progress));
                job.setUpdatedAt(LocalDateTime.now());
                jobMapper.updateById(job);

                if (transformHrtBom == 0) {
                    log.info("job {} matching completed at poll {}", job.getJobUuid(), i + 1);
                    break;
                }
                if (transformHrtBom == 2) {
                    return StepResult.failed("匹配服务转换失败 (transformHrtBom=2)");
                }
            }

            // 检查是否超时
            if (statusResp == null || (statusResp.getTransformHrtBom() != null && statusResp.getTransformHrtBom() != 0)) {
                return StepResult.failed("匹配服务超时（轮询 " + MAX_POLLS + " 次）");
            }

            // 2. 获取 importNo
            String importNo = statusResp.getImportNo();
            if (importNo == null || importNo.isBlank()) {
                return StepResult.failed("匹配完成但 importNo 为空");
            }

            // 3. 拉取匹配结果统计
            EarlyBomQuery query = EarlyBomQuery.builder()
                .custNo(job.getCustomerCode())
                .importNo(importNo)
                .pageNo(1).pageSize(1)
                .build();
            EarlyBomPageResponse result = bomServiceClient.getEarlyBomList(query);

            long totalRows = result != null && result.getResult() != null ? result.getResult().getTotal() : 0;

            // 拉已匹配行统计
            EarlyBomQuery matchedQuery = EarlyBomQuery.builder()
                .custNo(job.getCustomerCode())
                .importNo(importNo)
                .status(1)
                .pageNo(1).pageSize(1)
                .build();
            EarlyBomPageResponse matchedResult = bomServiceClient.getEarlyBomList(matchedQuery);
            long matchedRows = matchedResult != null && matchedResult.getResult() != null
                ? matchedResult.getResult().getTotal() : 0;
            long unmatchedRows = totalRows - matchedRows;

            // 4. 更新 job
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("totalRows", totalRows);
            stats.put("matchedRows", matchedRows);
            stats.put("unmatchedRows", unmatchedRows);
            stats.put("importNo", importNo);
            job.setStats(objectMapper.writeValueAsString(stats));
            job.setExtResultSynced(false);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            log.info("job {} matching result: total={}, matched={}, unmatched={}",
                job.getJobUuid(), totalRows, matchedRows, unmatchedRows);

            // P4：有未匹配行且启用参数匹配时，走 MATCHING_PARAM
            boolean hasGray = unmatchedRows > 0;
            boolean paramEnabled = bomProperties.isEnableParamMatch();
            if (hasGray && paramEnabled) {
                return StepResult.success("MATCHING_PARAM");
            }
            return StepResult.success("ASSEMBLING");

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return StepResult.failed("MATCHING_DET interrupted");
        } catch (Exception e) {
            log.error("MATCHING_DET step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("MATCHING_DET failed: " + e.getMessage());
        }
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 幂等：重置 ext 状态（但保留 extJobId — 匹配已经触发了）
        job.setExtStatus(null);
        job.setExtResultSynced(false);
        jobMapper.updateById(job);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readProgress(BomJobDO job) throws Exception {
        if (job.getProgress() == null || job.getProgress().isEmpty()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
    }
}
