package com.richard.fyoung.bom.pipeline.steps;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.dto.EarlyBomPageResponse;
import com.richard.fyoung.bom.client.dto.EarlyBomQuery;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.enhance.MpnNormEnhancer;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ASSEMBLING 步骤：将匹配服务的 EarlyBom 结果拉取并存入 Agent 的 bom_match_result 表。
 *
 * <p>V3 编排器逻辑（不用 ConvertResultResponse，改用 getEarlyBomList 分页拉取）：
 * 1. 从 job.stats 获取 importNo
 * 2. 分页拉取 getEarlyBomList
 * 3. 已匹配行写入 bom_match_result（risk_level=GREEN）
 * 4. 未匹配行也写入 bom_match_result（risk_level=GRAY，待后续增强）
 * 5. 更新 job 统计 → REVIEW_READY</p>
 */
@Slf4j
@Component("assemblingStepHandler")
@RequiredArgsConstructor
public class AssemblingStepHandler implements StepHandler {

    private final BomServiceClient bomServiceClient;
    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final MpnNormEnhancer mpnNormEnhancer;
    private final ObjectMapper objectMapper;

    private static final int PAGE_SIZE = 500;

    @Override
    public void cleanupPrevious(BomJobDO job) {
        resultMapper.delete(new LambdaQueryWrapper<BomMatchResultDO>()
            .eq(BomMatchResultDO::getJobId, job.getId()));
    }

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            // 1. 从 stats 获取 importNo
            Map<String, Object> stats = readStats(job);
            String importNo = (String) stats.get("importNo");
            if (importNo == null || importNo.isBlank()) {
                return StepResult.failed("importNo 为空，MATCHING_DET 步骤可能未完成");
            }

            // 2. 分页拉取所有结果
            List<BomMatchResultDO> allResults = new ArrayList<>();
            int pageNo = 1;
            long totalFetched = 0;
            long expectedTotal = stats.get("totalRows") != null ? ((Number) stats.get("totalRows")).longValue() : Long.MAX_VALUE;

            while (totalFetched < expectedTotal) {
                EarlyBomQuery query = EarlyBomQuery.builder()
                    .custNo(job.getCustomerCode())
                    .importNo(importNo)
                    .pageNo(pageNo).pageSize(PAGE_SIZE)
                    .build();
                EarlyBomPageResponse page = bomServiceClient.getEarlyBomList(query);
                if (page == null || page.getResult() == null || page.getResult().getRecords() == null
                    || page.getResult().getRecords().isEmpty()) {
                    break;
                }

                expectedTotal = page.getResult().getTotal();

                for (EarlyBomPageResponse.EarlyBomRow row : page.getResult().getRecords()) {
                    BomMatchResultDO r = convertRow(job, row);
                    allResults.add(r);
                }

                totalFetched += page.getResult().getRecords().size();
                pageNo++;
            }

            // 3. 批量插入
            for (BomMatchResultDO r : allResults) {
                resultMapper.insert(r);
            }

            // 4. 统计
            long greenRows = allResults.stream().filter(r -> "GREEN".equals(r.getRiskLevel())).count();
            long grayRows = allResults.stream().filter(r -> "GRAY".equals(r.getRiskLevel())).count();

            stats.put("resultRows", allResults.size());
            stats.put("greenRows", greenRows);
            stats.put("grayRows", grayRows);
            job.setStats(objectMapper.writeValueAsString(stats));
            job.setExtResultSynced(true);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            log.info("job {} assembling done: {} total, {} green, {} gray",
                job.getJobUuid(), allResults.size(), greenRows, grayRows);

            return StepResult.success("HISTORY_DET");

        } catch (Exception e) {
            log.error("ASSEMBLING step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("ASSEMBLING failed: " + e.getMessage());
        }
    }

    private BomMatchResultDO convertRow(BomJobDO job, EarlyBomPageResponse.EarlyBomRow row) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setTenantId(job.getTenantId());
        r.setJobId(job.getId());
        r.setExtRowId(row.getId());
        r.setSeq(1);

        boolean matched = row.getStatus() != null && row.getStatus() == 1;
        if (matched) {
            r.setMaterialCode(row.getHetMaterialNo());
            r.setSource(row.getRemarks());
            r.setMatchStatus(1);
            r.setRiskLevel("GREEN");
            r.setReasonCodes("[]");
        } else {
            r.setMaterialCode(null);
            r.setMatchStatus(0);
            r.setRiskLevel("GRAY");
            r.setReasonCodes("[\"UNMATCHED_L123\"]");
            r.setReasonText("Level 1~3 确定性匹配未命中，待 Level 0/4 增强");
        }
        r.setMajor(row.getMajor() != null ? row.getMajor() : "MAIN");

        // P3 冗余客户侧字段，供历史沉淀使用
        r.setCustMaterialNo(row.getCustMaterialNo());
        r.setMpnA(row.getMpnA());
        r.setDescription(row.getDescription());
        r.setWrapper(row.getWrapper());

        // P5 MPN 归一化
        r.setMpnNorm(mpnNormEnhancer.normalizeMpn(row.getMpnA()));

        return r;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readStats(BomJobDO job) throws Exception {
        if (job.getStats() == null || job.getStats().isEmpty()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(job.getStats(), new TypeReference<>() {});
    }
}
