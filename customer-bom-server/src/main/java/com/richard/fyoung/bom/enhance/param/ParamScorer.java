package com.richard.fyoung.bom.enhance.param;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomL4MatchProfileDO;
import com.richard.fyoung.bom.domain.entity.MaterialMasterMirrorDO;
import com.richard.fyoung.bom.domain.entity.MaterialParamNormDO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 参数匹配评分器。
 *
 * <p>评分公式（对齐设计文档 §7.8）：
 * base_score = 60（硬约束全一致）
 *            + 30 × Σ(w_i × match_i) / Σ(w_i)
 *            + 10 × [制造商一致]
 * match_i: 一致=1, 物料侧缺失=0.5, 不一致=0</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ParamScorer {

    private final ObjectMapper objectMapper;

    private static final BigDecimal HARD_BASE = new BigDecimal("60");
    private static final BigDecimal SOFT_MAX = new BigDecimal("30");
    private static final BigDecimal MFR_BONUS = new BigDecimal("10");

    /**
     * 对候选物料列表评分并分配等价组。
     */
    public List<ScoredCandidate> scoreAndGroup(
            List<String> materialCodes,
            Map<String, NormAttr> customerAttrs,
            BomL4MatchProfileDO profile,
            Map<String, Map<String, MaterialParamNormDO>> candidateAttrsMap,
            Map<String, MaterialMasterMirrorDO> masterMap,
            String customerMfr) {

        List<String> softAttrs = parseJsonArray(profile.getSoftAttrs());
        Map<String, BigDecimal> softWeights = parseSoftWeights(profile.getSoftWeights());

        List<ScoredCandidate> scored = new ArrayList<>();

        for (String code : materialCodes) {
            Map<String, MaterialParamNormDO> materialAttrs =
                    candidateAttrsMap.getOrDefault(code, Map.of());
            MaterialMasterMirrorDO master = masterMap.get(code);

            BigDecimal softScore = computeSoftScore(customerAttrs, materialAttrs, softAttrs, softWeights);
            BigDecimal mfrScore = computeMfrScore(customerMfr, master);
            BigDecimal total = HARD_BASE.add(softScore).add(mfrScore);

            Map<String, ScoredCandidate.AttrComparison> attrDiff =
                    buildAttrDiff(customerAttrs, materialAttrs, softAttrs);

            scored.add(ScoredCandidate.builder()
                    .materialCode(code)
                    .score(total)
                    .manufacturerCode(master != null ? master.getManufacturerCode() : null)
                    .manufacturerName(master != null ? master.getManufacturerName() : null)
                    .attrDiff(attrDiff)
                    .build());
        }

        // 排序：分数降序
        scored.sort(Comparator.comparing(ScoredCandidate::getScore).reversed());

        // 分配等价组
        assignEquivGroups(scored, customerAttrs, candidateAttrsMap, softAttrs);

        return scored;
    }

    /**
     * 判断是否存在得分接近的不同等价组（差 < 10 分）。
     */
    public boolean hasCloseEquivGroups(List<ScoredCandidate> scored) {
        if (scored.size() < 2) return false;

        Map<Integer, BigDecimal> groupMaxScores = new LinkedHashMap<>();
        for (ScoredCandidate c : scored) {
            groupMaxScores.merge(c.getEquivGroup(), c.getScore(), BigDecimal::max);
        }

        List<BigDecimal> topScores = groupMaxScores.values().stream()
                .sorted(Comparator.reverseOrder())
                .limit(2)
                .toList();

        if (topScores.size() < 2) return false;
        return topScores.get(0).subtract(topScores.get(1)).compareTo(new BigDecimal("10")) < 0;
    }

    /**
     * 判断 top 候选是否有软约束不一致。
     */
    public boolean hasSoftMismatch(ScoredCandidate top) {
        if (top.getAttrDiff() == null) return false;
        return top.getAttrDiff().values().stream()
                .anyMatch(c -> "MISMATCH".equals(c.getMatch()));
    }

    // ==================== 内部方法 ====================

    BigDecimal computeSoftScore(Map<String, NormAttr> customerAttrs,
                                 Map<String, MaterialParamNormDO> materialAttrs,
                                 List<String> softAttrCodes,
                                 Map<String, BigDecimal> softWeights) {
        BigDecimal totalWeight = BigDecimal.ZERO;
        BigDecimal weightedMatch = BigDecimal.ZERO;
        boolean hasAnySoftAttr = false;

        for (String attr : softAttrCodes) {
            NormAttr customer = customerAttrs.get(attr);
            if (customer == null) continue; // 客户未提供，不参与评分

            hasAnySoftAttr = true;
            BigDecimal weight = softWeights.getOrDefault(attr, BigDecimal.ONE);
            totalWeight = totalWeight.add(weight);

            MaterialParamNormDO material = materialAttrs.get(attr);
            if (material == null) {
                // 物料侧缺失 → 0.5
                weightedMatch = weightedMatch.add(weight.multiply(new BigDecimal("0.5")));
            } else if (attrMatches(customer, material)) {
                // 一致 → 1
                weightedMatch = weightedMatch.add(weight);
            }
            // 不一致 → 0（不加）
        }

        if (!hasAnySoftAttr) {
            // 客户未提供任何软属性 → 按 0.5 计（= 15 分）
            return SOFT_MAX.multiply(new BigDecimal("0.5"));
        }
        if (totalWeight.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO;

        return SOFT_MAX.multiply(weightedMatch).divide(totalWeight, MathContext.DECIMAL64);
    }

    BigDecimal computeMfrScore(String customerMfr, MaterialMasterMirrorDO master) {
        if (!StringUtils.hasText(customerMfr) || master == null) return BigDecimal.ZERO;
        String matMfr = master.getManufacturerName();
        if (!StringUtils.hasText(matMfr)) return BigDecimal.ZERO;
        return customerMfr.equalsIgnoreCase(matMfr) ? MFR_BONUS : BigDecimal.ZERO;
    }

    public boolean attrMatches(NormAttr customer, MaterialParamNormDO material) {
        if (customer.isNumeric() && material.getNormNumber() != null) {
            BigDecimal diff = customer.getNormNumber().subtract(material.getNormNumber()).abs();
            BigDecimal threshold = customer.getNormNumber().abs()
                    .multiply(new BigDecimal("1e-6"));
            return diff.compareTo(threshold) <= 0;
        }
        if (customer.getNormText() != null && material.getNormText() != null) {
            return customer.getNormText().equalsIgnoreCase(material.getNormText());
        }
        return false;
    }

    Map<String, ScoredCandidate.AttrComparison> buildAttrDiff(
            Map<String, NormAttr> customerAttrs,
            Map<String, MaterialParamNormDO> materialAttrs,
            List<String> softAttrCodes) {
        Map<String, ScoredCandidate.AttrComparison> diff = new LinkedHashMap<>();

        Set<String> allAttrs = new LinkedHashSet<>(customerAttrs.keySet());
        allAttrs.addAll(softAttrCodes);

        for (String attr : allAttrs) {
            NormAttr customer = customerAttrs.get(attr);
            MaterialParamNormDO material = materialAttrs.get(attr);

            String customerVal = customer != null ? customer.getSourceText() : null;
            String materialVal = material != null
                    ? (material.getNormText() != null ? material.getNormText()
                    : (material.getNormNumber() != null ? material.getNormNumber().toPlainString() : null))
                    : null;

            String match;
            if (customer == null) {
                match = "CUSTOMER_MISSING";
            } else if (material == null) {
                match = "MATERIAL_MISSING";
            } else if (attrMatches(customer, material)) {
                match = "EXACT";
            } else {
                match = "MISMATCH";
            }

            diff.put(attr, ScoredCandidate.AttrComparison.builder()
                    .customer(customerVal).material(materialVal).match(match).build());
        }
        return diff;
    }

    void assignEquivGroups(List<ScoredCandidate> scored,
                            Map<String, NormAttr> customerAttrs,
                            Map<String, Map<String, MaterialParamNormDO>> candidateAttrsMap,
                            List<String> comparableAttrs) {
        // 生成属性签名 → 等价组
        Map<String, Integer> signatureToGroup = new LinkedHashMap<>();
        int nextGroup = 1;

        for (ScoredCandidate c : scored) {
            String sig = computeAttrSignature(c.getMaterialCode(), candidateAttrsMap, comparableAttrs);
            if (!signatureToGroup.containsKey(sig)) {
                signatureToGroup.put(sig, nextGroup++);
            }
            c.setEquivGroup(signatureToGroup.get(sig));
        }
    }

    private String computeAttrSignature(String materialCode,
                                         Map<String, Map<String, MaterialParamNormDO>> attrsMap,
                                         List<String> attrs) {
        Map<String, MaterialParamNormDO> materialAttrs = attrsMap.getOrDefault(materialCode, Map.of());
        StringBuilder sb = new StringBuilder();
        for (String attr : attrs) {
            MaterialParamNormDO p = materialAttrs.get(attr);
            if (p != null) {
                sb.append(attr).append("=");
                if (p.getNormNumber() != null) {
                    sb.append(p.getNormNumber().toPlainString());
                } else if (p.getNormText() != null) {
                    sb.append(p.getNormText());
                }
            }
            sb.append("|");
        }
        return sb.toString();
    }

    private List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, BigDecimal> parseSoftWeights(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
