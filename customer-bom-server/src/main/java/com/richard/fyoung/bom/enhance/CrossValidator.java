package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.*;
import com.richard.fyoung.bom.enhance.param.NormAttr;
import com.richard.fyoung.bom.enhance.param.ParamScorer;
import com.richard.fyoung.bom.enhance.param.ParameterExtractor;
import com.richard.fyoung.bom.mapper.*;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 交叉校验器：对 L1~3 已命中的 GREEN 行执行参数反向验证。
 * <p>核心逻辑：用 ParameterExtractor 从客户描述提取参数，
 * 与匹配物料在 material_param_norm 中的参数逐属性对比。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrossValidator {

    private final BomMatchResultMapper resultMapper;
    private final MaterialMasterMirrorMapper masterMapper;
    private final BomL4MatchProfileMapper profileMapper;
    private final MaterialParamNormMapper paramNormMapper;
    private final BomParamExtractionMapper extractionMapper;
    private final ParameterExtractor parameterExtractor;
    private final ParamScorer paramScorer;
    private final ObjectMapper objectMapper;

    /**
     * 对 job 中的 GREEN 行执行交叉校验。
     */
    public CrossCheckSummary crossCheck(Long jobId) {
        CrossCheckSummary summary = new CrossCheckSummary();

        List<BomMatchResultDO> greenResults = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                        .eq(BomMatchResultDO::getJobId, jobId)
                        .eq(BomMatchResultDO::getRiskLevel, "GREEN")
                        .eq(BomMatchResultDO::getMatchStatus, 1));

        summary.setTotalGreenRows(greenResults.size());
        if (greenResults.isEmpty()) return summary;

        for (BomMatchResultDO result : greenResults) {
            CrossCheckResult checkResult = checkOneRow(jobId, result);

            switch (checkResult.getStatus()) {
                case "PASS" -> summary.setPassRows(summary.getPassRows() + 1);
                case "WARN" -> summary.setWarnRows(summary.getWarnRows() + 1);
                case "FAIL" -> summary.setFailRows(summary.getFailRows() + 1);
                case "SKIPPED" -> summary.setSkippedRows(summary.getSkippedRows() + 1);
            }

            if (!"SKIPPED".equals(checkResult.getStatus())) {
                summary.setCheckedRows(summary.getCheckedRows() + 1);
            }

            // 更新结果行
            result.setCrossCheckStatus(checkResult.getStatus());
            try {
                result.setCrossCheckDetail(objectMapper.writeValueAsString(checkResult));
            } catch (Exception e) {
                log.warn("Failed to serialize cross check detail for row {}", result.getExtRowId(), e);
            }
            resultMapper.updateById(result);
        }

        log.info("Cross check for job: total={}, checked={}, pass={}, warn={}, fail={}, skipped={}",
                summary.getTotalGreenRows(), summary.getCheckedRows(),
                summary.getPassRows(), summary.getWarnRows(),
                summary.getFailRows(), summary.getSkippedRows());

        return summary;
    }

    private CrossCheckResult checkOneRow(Long jobId, BomMatchResultDO result) {
        CrossCheckResult cr = new CrossCheckResult();
        cr.setExtRowId(result.getExtRowId());

        String materialCode = result.getMaterialCode();
        if (!StringUtils.hasText(materialCode)) {
            cr.setStatus("SKIPPED");
            cr.setSkipReason("无匹配物料编码");
            return cr;
        }

        // 1. 获取物料的 L4 分类
        MaterialMasterMirrorDO master = masterMapper.selectById(materialCode);
        if (master == null || !StringUtils.hasText(master.getLevel4Code())) {
            cr.setStatus("SKIPPED");
            cr.setSkipReason("物料不在镜像表或无 L4 分类");
            return cr;
        }

        cr.setLevel4Code(master.getLevel4Code());

        // 2. 加载 L4 配置
        BomL4MatchProfileDO profile = profileMapper.selectById(master.getLevel4Code());
        if (profile == null || !Boolean.TRUE.equals(profile.getEnabled())) {
            cr.setStatus("SKIPPED");
            cr.setSkipReason("无 L4 匹配配置");
            return cr;
        }

        // 3. 从客户描述提取参数
        Map<String, NormAttr> customerAttrs = parameterExtractor.extractDeterministic(
                result.getDescription(), result.getWrapper());

        if (customerAttrs.isEmpty()) {
            cr.setStatus("SKIPPED");
            cr.setSkipReason("无法从客户描述提取参数");
            return cr;
        }

        // 4. 加载匹配物料的参数
        List<MaterialParamNormDO> materialParams = paramNormMapper.selectList(
                new LambdaQueryWrapper<MaterialParamNormDO>()
                        .eq(MaterialParamNormDO::getMaterialCode, materialCode));

        Map<String, MaterialParamNormDO> materialAttrMap = new LinkedHashMap<>();
        for (MaterialParamNormDO mp : materialParams) {
            materialAttrMap.put(mp.getAttributeCode(), mp);
        }

        if (materialAttrMap.isEmpty()) {
            cr.setStatus("SKIPPED");
            cr.setSkipReason("物料在 material_param_norm 中无参数数据");
            return cr;
        }

        // 5. 逐属性对比
        List<String> hardAttrs = parseJsonArray(profile.getHardAttrs());
        List<String> softAttrs = parseJsonArray(profile.getSoftAttrs());
        List<ParamConflict> conflicts = new ArrayList<>();
        boolean hasHardConflict = false;
        boolean hasSoftConflict = false;

        for (String attrCode : hardAttrs) {
            NormAttr customer = customerAttrs.get(attrCode);
            MaterialParamNormDO material = materialAttrMap.get(attrCode);
            if (customer == null || material == null) continue;

            if (!paramScorer.attrMatches(customer, material)) {
                hasHardConflict = true;
                conflicts.add(buildConflict(attrCode, customer, material, true));
            }
        }

        for (String attrCode : softAttrs) {
            NormAttr customer = customerAttrs.get(attrCode);
            MaterialParamNormDO material = materialAttrMap.get(attrCode);
            if (customer == null || material == null) continue;

            if (!paramScorer.attrMatches(customer, material)) {
                hasSoftConflict = true;
                conflicts.add(buildConflict(attrCode, customer, material, false));
            }
        }

        cr.setConflicts(conflicts);

        // 6. 判定结果
        if (hasHardConflict) {
            cr.setStatus("FAIL");
        } else if (hasSoftConflict) {
            cr.setStatus("WARN");
        } else {
            cr.setStatus("PASS");
        }

        // 7. 写入 bom_param_extraction（purpose = CROSS_CHECK）
        writeExtraction(jobId, result, cr, customerAttrs);

        return cr;
    }

    private void writeExtraction(Long jobId, BomMatchResultDO result,
                                  CrossCheckResult cr, Map<String, NormAttr> customerAttrs) {
        try {
            BomParamExtractionDO pe = new BomParamExtractionDO();
            pe.setTenantId(result.getTenantId());
            pe.setJobId(jobId);
            pe.setExtRowId(result.getExtRowId());
            pe.setPurpose("CROSS_CHECK");
            pe.setLevel4Code(cr.getLevel4Code());
            pe.setNormAttrs(objectMapper.writeValueAsString(customerAttrs));
            pe.setCreatedAt(LocalDateTime.now());
            extractionMapper.insert(pe);
        } catch (Exception e) {
            log.warn("Failed to write CROSS_CHECK extraction for row {}", result.getExtRowId(), e);
        }
    }

    private ParamConflict buildConflict(String attrCode, NormAttr customer, MaterialParamNormDO material,
                                         boolean isHard) {
        ParamConflict c = new ParamConflict();
        c.setAttrCode(attrCode);
        c.setCustomerValue(customer.getSourceText());
        c.setMaterialValue(material.getNormText() != null ? material.getNormText()
                : (material.getNormNumber() != null ? material.getNormNumber().toPlainString() : null));
        c.setHard(isHard);
        return c;
    }

    private List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    // ==================== 内部 DTO ====================

    @Data
    public static class CrossCheckResult {
        private String extRowId;
        private String status;
        private String level4Code;
        private List<ParamConflict> conflicts = new ArrayList<>();
        private String skipReason;
    }

    @Data
    public static class ParamConflict {
        private String attrCode;
        private String customerValue;
        private String materialValue;
        private boolean hard;
    }

    @Data
    public static class CrossCheckSummary {
        private int totalGreenRows;
        private int checkedRows;
        private int passRows;
        private int warnRows;
        private int failRows;
        private int skippedRows;
    }
}
