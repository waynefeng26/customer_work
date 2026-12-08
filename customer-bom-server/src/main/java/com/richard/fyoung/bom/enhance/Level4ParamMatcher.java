package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.dto.JobOptionsSnapshot;
import com.richard.fyoung.bom.domain.entity.*;
import com.richard.fyoung.bom.enhance.classify.Level1Classifier;
import com.richard.fyoung.bom.enhance.classify.Level1Result;
import com.richard.fyoung.bom.enhance.param.*;
import com.richard.fyoung.bom.mapper.BomL4MatchProfileMapper;
import com.richard.fyoung.bom.mapper.BomMatchCandidateMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.mapper.BomParamExtractionMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 第 4 级：参数匹配编排器。
 * <p>编排 L1 分类 → L4 候选生成 → L4 分类 → 参数抽取 → 候选查询 → 评分 → 写入。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Level4ParamMatcher {

    private final BomMatchResultMapper resultMapper;
    private final BomMatchCandidateMapper candidateMapper;
    private final BomParamExtractionMapper extractionMapper;
    private final BomL4MatchProfileMapper profileMapper;
    private final L4CandidateResolver l4CandidateResolver;
    private final Level1Classifier level1Classifier;
    private final MaterialClassifier materialClassifier;
    private final ParameterExtractor parameterExtractor;
    private final ParamCandidateQuery paramCandidateQuery;
    private final ParamScorer paramScorer;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    /**
     * 对任务中仍为 GRAY 的行执行 Level 4 参数匹配。
     */
    public ParamMatchSummary matchFromParams(Long jobId, BomJobDO job) {
        ParamMatchSummary summary = new ParamMatchSummary();

        // 1. 查 GRAY 行
        List<BomMatchResultDO> grayResults = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                        .eq(BomMatchResultDO::getJobId, jobId)
                        .eq(BomMatchResultDO::getMatchStatus, 0));

        summary.setTotalGrayRows(grayResults.size());
        if (grayResults.isEmpty()) return summary;

        // 2. 构建 L1 分类请求
        List<ClassificationRequest> l1Requests = new ArrayList<>();
        Map<String, BomMatchResultDO> resultMap = new LinkedHashMap<>();

        for (BomMatchResultDO result : grayResults) {
            l1Requests.add(ClassificationRequest.builder()
                    .extRowId(result.getExtRowId())
                    .description(result.getDescription())
                    .wrapper(result.getWrapper())
                    .custMaterialName(result.getCustMaterialNo())
                    .build());
            resultMap.put(result.getExtRowId(), result);
        }

        // 3. L1 分类
        List<Level1Result> l1Results = level1Classifier.classifyLevel1Batch(l1Requests);
        Map<String, Level1Result> l1Map = new LinkedHashMap<>();
        for (Level1Result l1r : l1Results) {
            l1Map.put(l1r.getExtRowId(), l1r);
        }

        // 4. 过滤非元器件 + 生成 L4 候选 + 构建 L4 分类请求
        List<ClassificationRequest> requests = new ArrayList<>();
        for (BomMatchResultDO result : grayResults) {
            Level1Result l1r = l1Map.get(result.getExtRowId());
            if (l1r == null || !l1r.isInScope() || l1r.getLevel1Code() == null) {
                summary.setNotComponentRows(summary.getNotComponentRows() + 1);
                continue;
            }

            Map<String, String> l4Candidates = l4CandidateResolver.resolveByLevel1(l1r.getLevel1Code());
            if (l4Candidates.isEmpty()) {
                continue;
            }

            requests.add(ClassificationRequest.builder()
                    .extRowId(result.getExtRowId())
                    .description(result.getDescription())
                    .wrapper(result.getWrapper())
                    .custMaterialName(result.getCustMaterialNo())
                    .l4Candidates(l4Candidates)
                    .build());
        }

        if (requests.isEmpty()) return summary;

        // 5. 批量 L4 分类 + 参数抽取
        List<ClassificationResult> classifiedList = materialClassifier.classifyBatch(requests);

        // 6. 逐行处理
        // 候选物料的状态与料号段，取自用户创建任务时选的过滤条件（缺省 = 试产+批量 / 传统家电）
        JobOptionsSnapshot options = JobOptionsSnapshot.parse(job == null ? null : job.getOptions(), objectMapper);
        List<String> allowedStatuses = options.getMaterialStatus();
        String deptPrefix = options.deptEnum().materialPrefix();

        for (ClassificationResult cr : classifiedList) {
            BomMatchResultDO result = resultMap.get(cr.getExtRowId());
            if (result == null) continue;

            // 6a. 非元器件（L4 分类器也可能判定为非元器件）
            if (!cr.isComponent()) {
                summary.setNotComponentRows(summary.getNotComponentRows() + 1);
                continue;
            }

            // 4b. 分类失败
            if (!cr.isClassified()) {
                summary.setRemainGrayRows(summary.getRemainGrayRows() + 1);
                continue;
            }

            summary.setClassifiedRows(summary.getClassifiedRows() + 1);

            // 4c. 确定性参数抽取 + LLM 合并
            Map<String, NormAttr> deterministicAttrs = parameterExtractor.extractDeterministic(
                    result.getDescription(), result.getWrapper());
            Map<String, NormAttr> allAttrs = parameterExtractor.mergeWithLlm(
                    deterministicAttrs, cr.getNormAttrs());

            // 4d. 检查 profile
            BomL4MatchProfileDO profile = profileMapper.selectById(cr.getLevel4Code());
            if (profile == null || !Boolean.TRUE.equals(profile.getEnabled())) {
                summary.setNoProfileRows(summary.getNoProfileRows() + 1);
                writeExtraction(jobId, result, cr, allAttrs, List.of(), "SKIPPED_NO_PROFILE");
                continue;
            }

            // 4e. 识别缺失硬约束
            List<String> missingHard = parameterExtractor.findMissingHard(allAttrs, profile);

            // 4f. 写入 bom_param_extraction
            writeExtraction(jobId, result, cr, allAttrs, missingHard, null);

            // 4g. 构建硬约束属性用于查询
            List<String> hardAttrCodes = parseJsonArray(profile.getHardAttrs());
            List<NormAttr> hardAttrs = new ArrayList<>();
            for (String attrCode : hardAttrCodes) {
                NormAttr attr = allAttrs.get(attrCode);
                if (attr != null) hardAttrs.add(attr);
            }

            // 缺失硬约束时仍查询（但结果标记 MISSING_HARD）
            if (hardAttrs.isEmpty()) {
                summary.setRemainGrayRows(summary.getRemainGrayRows() + 1);
                continue;
            }

            // 4h. 候选查询
            List<String> candidateCodes = paramCandidateQuery.queryByHardConstraints(
                    cr.getLevel4Code(), hardAttrs, allowedStatuses, deptPrefix);

            if (candidateCodes.isEmpty()) {
                summary.setRemainGrayRows(summary.getRemainGrayRows() + 1);
                continue;
            }

            // 4i. 加载候选属性 + 评分
            Map<String, Map<String, MaterialParamNormDO>> candidateAttrsMap =
                    paramCandidateQuery.loadCandidateAttrs(candidateCodes, cr.getLevel4Code());
            Map<String, MaterialMasterMirrorDO> masterMap =
                    paramCandidateQuery.loadMasterData(candidateCodes);

            List<ScoredCandidate> scored = paramScorer.scoreAndGroup(
                    candidateCodes, allAttrs, profile, candidateAttrsMap, masterMap, null);

            if (scored.isEmpty()) {
                summary.setRemainGrayRows(summary.getRemainGrayRows() + 1);
                continue;
            }

            // 4j. 写入候选 + 更新结果
            writeCandidatesAndUpdateResult(jobId, result, scored, cr, missingHard);
            summary.setMatchedRows(summary.getMatchedRows() + 1);

            String risk = determineRiskLevel(missingHard, scored);
            if ("YELLOW".equals(risk)) {
                summary.setYellowRows(summary.getYellowRows() + 1);
            } else {
                summary.setOrangeRows(summary.getOrangeRows() + 1);
            }
        }

        // 未处理的行算 remainGray
        int processedRows = summary.getClassifiedRows() + summary.getNotComponentRows();
        summary.setRemainGrayRows(summary.getTotalGrayRows() - processedRows
                - summary.getNoProfileRows() + summary.getRemainGrayRows());

        log.info("Level 4 param match for job: total={}, classified={}, matched={}, yellow={}, orange={}",
                summary.getTotalGrayRows(), summary.getClassifiedRows(),
                summary.getMatchedRows(), summary.getYellowRows(), summary.getOrangeRows());

        return summary;
    }

    private void writeExtraction(Long jobId, BomMatchResultDO result,
                                  ClassificationResult cr, Map<String, NormAttr> allAttrs,
                                  List<String> missingHard, String paramStatus) {
        try {
            BomParamExtractionDO pe = new BomParamExtractionDO();
            pe.setTenantId(result.getTenantId());
            pe.setJobId(jobId);
            pe.setExtRowId(result.getExtRowId());
            pe.setPurpose("MATCH");
            pe.setLevel4Code(cr.getLevel4Code());
            pe.setL4Confidence(BigDecimal.valueOf(cr.getL4Confidence()));
            pe.setNormAttrs(objectMapper.writeValueAsString(allAttrs));
            pe.setMissingHard(objectMapper.writeValueAsString(missingHard));
            pe.setLlmCallId(cr.getLlmCallId());
            pe.setCreatedAt(LocalDateTime.now());
            extractionMapper.insert(pe);
        } catch (Exception e) {
            log.error("Failed to write param extraction for row {}", result.getExtRowId(), e);
        }
    }

    private void writeCandidatesAndUpdateResult(Long jobId, BomMatchResultDO result,
                                                 List<ScoredCandidate> scored,
                                                 ClassificationResult cr,
                                                 List<String> missingHard) {
        try {
            // 写 top 候选
            ScoredCandidate top = scored.get(0);
            BomMatchCandidateDO candidate = new BomMatchCandidateDO();
            candidate.setTenantId(result.getTenantId());
            candidate.setJobId(jobId);
            candidate.setExtRowId(result.getExtRowId());
            candidate.setMaterialCode(top.getMaterialCode());
            candidate.setSource("PARAM");
            candidate.setSourceDetail("{\"l4\":\"" + cr.getLevel4Code()
                    + "\",\"confidence\":" + cr.getL4Confidence() + "}");
            candidate.setBaseScore(top.getScore());
            candidate.setEquivGroup(top.getEquivGroup());
            candidate.setAttrDiff(objectMapper.writeValueAsString(top.getAttrDiff()));
            candidate.setCreatedAt(LocalDateTime.now());
            candidateMapper.insert(candidate);

            // 更新结果行
            result.setMaterialCode(top.getMaterialCode());
            result.setCandidateId(candidate.getId());
            result.setSource("PARAM");
            result.setScore(top.getScore());
            result.setMatchStatus(1);

            String risk = determineRiskLevel(missingHard, scored);
            result.setRiskLevel(risk);

            String reasonCode;
            String reasonText;
            if (!missingHard.isEmpty()) {
                reasonCode = "R_PARAM_MISSING_HARD";
                reasonText = "参数匹配：缺少硬约束属性 " + missingHard;
            } else if (paramScorer.hasCloseEquivGroups(scored)) {
                reasonCode = "R_PARAM_CLOSE";
                reasonText = "参数匹配：存在得分接近的候选";
            } else if (paramScorer.hasSoftMismatch(top)) {
                reasonCode = "R_PARAM_PARTIAL";
                reasonText = "参数匹配：软约束有不一致";
            } else {
                reasonCode = "R_PARAM_FULL";
                reasonText = "参数匹配：硬约束全一致";
            }
            result.setReasonCodes("[\"" + reasonCode + "\"]");
            result.setReasonText(reasonText);

            // 备选候选存入 altCandidates
            if (scored.size() > 1) {
                List<Map<String, Object>> alts = new ArrayList<>();
                for (int i = 1; i < Math.min(scored.size(), 6); i++) {
                    ScoredCandidate alt = scored.get(i);
                    alts.add(Map.of(
                            "materialCode", alt.getMaterialCode(),
                            "score", alt.getScore(),
                            "equivGroup", alt.getEquivGroup()));
                }
                result.setAltCandidates(objectMapper.writeValueAsString(alts));
            }

            resultMapper.updateById(result);
        } catch (Exception e) {
            log.error("Failed to write candidate/result for row {}", result.getExtRowId(), e);
        }
    }

    String determineRiskLevel(List<String> missingHard, List<ScoredCandidate> scored) {
        if (missingHard != null && !missingHard.isEmpty()) return "ORANGE";
        if (paramScorer.hasCloseEquivGroups(scored)) return "ORANGE";
        if (!scored.isEmpty() && paramScorer.hasSoftMismatch(scored.get(0))) return "ORANGE";
        return "YELLOW";
    }

    private List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    @Data
    public static class ParamMatchSummary {
        private int totalGrayRows;
        private int classifiedRows;
        private int notComponentRows;
        private int noProfileRows;
        private int matchedRows;
        private int yellowRows;
        private int orangeRows;
        private int remainGrayRows;
    }
}
