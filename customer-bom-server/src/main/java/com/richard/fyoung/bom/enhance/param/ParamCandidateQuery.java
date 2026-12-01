package com.richard.fyoung.bom.enhance.param;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.MaterialMasterMirrorDO;
import com.richard.fyoung.bom.domain.entity.MaterialParamNormDO;
import com.richard.fyoung.bom.mapper.MaterialMasterMirrorMapper;
import com.richard.fyoung.bom.mapper.MaterialParamNormMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 参数候选查询：按 L4 + 硬约束参数在 material_param_norm 中查询候选物料。
 *
 * <p>逻辑（对齐设计文档 §7.8）：
 * 对每个硬约束属性做独立查询，取交集 → 硬约束全匹配的物料。
 * LIMIT 500 避免候选爆炸。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ParamCandidateQuery {

    private final MaterialParamNormMapper paramNormMapper;
    private final MaterialMasterMirrorMapper masterMapper;

    private static final int MAX_CANDIDATES = 500;

    /**
     * 查询硬约束全匹配的候选物料编码。
     *
     * @param level4Code      L4 分类编码
     * @param hardAttrs       硬约束属性列表
     * @param allowedStatuses 允许的物料状态（如 ["AP","CA"]）
     * @param deptPrefix      部门料号前缀（如 "20"）
     * @return 候选物料编码列表（硬约束全匹配）
     */
    public List<String> queryByHardConstraints(String level4Code,
                                                List<NormAttr> hardAttrs,
                                                List<String> allowedStatuses,
                                                String deptPrefix) {
        if (hardAttrs == null || hardAttrs.isEmpty()) return List.of();

        Set<String> candidates = null;

        for (NormAttr attr : hardAttrs) {
            List<String> matched = queryByAttr(level4Code, attr, allowedStatuses, deptPrefix);
            Set<String> matchedSet = new LinkedHashSet<>(matched);

            if (candidates == null) {
                candidates = matchedSet;
            } else {
                candidates.retainAll(matchedSet);
            }

            if (candidates.isEmpty()) {
                log.debug("No candidates after hard attr {}, stopping early", attr.getAttrCode());
                return List.of();
            }
        }

        List<String> result = new ArrayList<>(candidates);
        if (result.size() > MAX_CANDIDATES) {
            result = result.subList(0, MAX_CANDIDATES);
        }

        log.debug("ParamCandidateQuery: l4={}, hardAttrs={}, found={} candidates",
                level4Code, hardAttrs.size(), result.size());
        return result;
    }

    /**
     * 加载候选物料的所有属性值（用于软约束评分）。
     */
    public Map<String, Map<String, MaterialParamNormDO>> loadCandidateAttrs(
            List<String> materialCodes, String level4Code) {
        if (materialCodes.isEmpty()) return Map.of();

        List<MaterialParamNormDO> all = paramNormMapper.selectList(
                new LambdaQueryWrapper<MaterialParamNormDO>()
                        .eq(MaterialParamNormDO::getLevel4Code, level4Code)
                        .in(MaterialParamNormDO::getMaterialCode, materialCodes));

        Map<String, Map<String, MaterialParamNormDO>> result = new LinkedHashMap<>();
        for (MaterialParamNormDO p : all) {
            result.computeIfAbsent(p.getMaterialCode(), k -> new LinkedHashMap<>())
                    .put(p.getAttributeCode(), p);
        }
        return result;
    }

    /**
     * 加载候选物料的主数据（制造商等）。
     */
    public Map<String, MaterialMasterMirrorDO> loadMasterData(List<String> materialCodes) {
        if (materialCodes.isEmpty()) return Map.of();
        return masterMapper.selectBatchIds(materialCodes).stream()
                .collect(Collectors.toMap(MaterialMasterMirrorDO::getMaterialCode, m -> m,
                        (a, b) -> a, LinkedHashMap::new));
    }

    private List<String> queryByAttr(String level4Code, NormAttr attr,
                                      List<String> statuses, String deptPrefix) {
        // 构造 MyBatis-Plus 查询（不用原生 SQL 避免注入）
        LambdaQueryWrapper<MaterialParamNormDO> wrapper = new LambdaQueryWrapper<MaterialParamNormDO>()
                .eq(MaterialParamNormDO::getLevel4Code, level4Code)
                .eq(MaterialParamNormDO::getAttributeCode, attr.getAttrCode());

        if (attr.isNumeric() && attr.getNormNumber() != null) {
            BigDecimal tolerance = attr.getNormNumber().abs()
                    .multiply(new BigDecimal("1e-6"));
            BigDecimal lo = attr.getNormNumber().subtract(tolerance);
            BigDecimal hi = attr.getNormNumber().add(tolerance);
            wrapper.between(MaterialParamNormDO::getNormNumber, lo, hi);
        } else if (attr.getNormText() != null) {
            wrapper.eq(MaterialParamNormDO::getNormText, attr.getNormText());
        } else {
            return List.of();
        }

        List<MaterialParamNormDO> matched = paramNormMapper.selectList(wrapper);

        // 再通过 master 表筛选状态和部门前缀
        Set<String> codes = matched.stream()
                .map(MaterialParamNormDO::getMaterialCode)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        if (codes.isEmpty()) return List.of();

        List<MaterialMasterMirrorDO> masters = masterMapper.selectList(
                new LambdaQueryWrapper<MaterialMasterMirrorDO>()
                        .in(MaterialMasterMirrorDO::getMaterialCode, codes)
                        .in(MaterialMasterMirrorDO::getStatus, statuses)
                        .likeRight(MaterialMasterMirrorDO::getMaterialCode, deptPrefix));

        return masters.stream()
                .map(MaterialMasterMirrorDO::getMaterialCode)
                .toList();
    }
}
