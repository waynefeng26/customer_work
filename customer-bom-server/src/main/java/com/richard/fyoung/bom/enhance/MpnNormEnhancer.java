package com.richard.fyoung.bom.enhance;

import com.richard.fyoung.bom.domain.entity.BomMfrAliasDO;
import com.richard.fyoung.bom.domain.entity.BomMpnSuffixRuleDO;
import com.richard.fyoung.bom.mapper.BomMfrAliasMapper;
import com.richard.fyoung.bom.mapper.BomMpnSuffixRuleMapper;
import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MPN 归一化增强器。
 * <p>三步流程：基础清理 → 后缀规则清理 → 制造商别名归一。
 * 替代 {@code Level0HistoryMatcher.normalizeMpn()} 的简单实现。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MpnNormEnhancer {

    private final BomMpnSuffixRuleMapper suffixRuleMapper;
    private final BomMfrAliasMapper mfrAliasMapper;

    /** key = manufacturerCode（大写），value = 编译后的正则列表；null key → 通用规则 */
    private Map<String, List<Pattern>> suffixPatterns = Map.of();
    /** 通用后缀规则（manufacturer_code IS NULL） */
    private List<Pattern> genericPatterns = List.of();
    /** key = 别名（大写），value = 标准名称 */
    private Map<String, String> mfrAliasMap = Map.of();

    @PostConstruct
    void init() {
        loadSuffixRules();
        loadMfrAliases();
    }

    private void loadSuffixRules() {
        try {
            List<BomMpnSuffixRuleDO> rules = suffixRuleMapper.selectList(null);
            Map<String, List<Pattern>> map = new LinkedHashMap<>();
            List<Pattern> generic = new ArrayList<>();

            for (BomMpnSuffixRuleDO rule : rules) {
                try {
                    Pattern p = Pattern.compile(rule.getSuffixRegex() + "$", Pattern.CASE_INSENSITIVE);
                    if (rule.getManufacturerCode() != null) {
                        map.computeIfAbsent(rule.getManufacturerCode().toUpperCase(), k -> new ArrayList<>()).add(p);
                    } else {
                        generic.add(p);
                    }
                } catch (Exception e) {
                    log.warn("Invalid suffix regex: id={}, regex={}", rule.getId(), rule.getSuffixRegex(), e);
                }
            }

            this.suffixPatterns = Map.copyOf(map);
            this.genericPatterns = List.copyOf(generic);
            log.info("Loaded {} MPN suffix rules ({} generic)", rules.size(), generic.size());
        } catch (Exception e) {
            log.warn("Failed to load MPN suffix rules, using empty set", e);
        }
    }

    private void loadMfrAliases() {
        try {
            List<BomMfrAliasDO> aliases = mfrAliasMapper.selectList(null);
            Map<String, String> map = new LinkedHashMap<>();
            for (BomMfrAliasDO alias : aliases) {
                map.put(alias.getAliasName().toUpperCase(), alias.getCanonicalName());
            }
            this.mfrAliasMap = Map.copyOf(map);
            log.info("Loaded {} manufacturer aliases", aliases.size());
        } catch (Exception e) {
            log.warn("Failed to load manufacturer aliases, using empty set", e);
        }
    }

    /**
     * MPN 归一化：基础清理 + 后缀规则清理。
     */
    public String normalizeMpn(String mpn) {
        return normalizeMpn(mpn, null);
    }

    /**
     * MPN 归一化（含制造商上下文用于后缀匹配）。
     */
    public String normalizeMpn(String mpn, String manufacturerCode) {
        if (!StringUtils.hasText(mpn)) return "";

        // Step 1: 基础清理
        String norm = mpn.strip().toUpperCase()
                .replaceAll("[\\s　]+", "")       // 去全/半角空白
                .replaceAll("[（）()]", "");        // 去中英文括号

        // Step 2: 后缀规则清理（先匹配指定制造商规则，再匹配通用规则）
        norm = applySuffixRules(norm, manufacturerCode);

        return norm;
    }

    /**
     * 制造商名称归一。
     */
    public String normalizeMfr(String mfrName) {
        if (!StringUtils.hasText(mfrName)) return null;
        String upper = mfrName.strip().toUpperCase();
        return mfrAliasMap.getOrDefault(upper, upper);
    }

    /**
     * 完整归一化：MPN + 制造商名称。
     */
    public NormResult normalize(String mpn, String mfrName) {
        NormResult result = new NormResult();

        String originalMpn = mpn != null ? mpn.strip().toUpperCase().replaceAll("[\\s　]+", "") : "";
        result.setNormalizedMpn(normalizeMpn(mpn, null));
        result.setSuffixCleaned(!originalMpn.equals(result.getNormalizedMpn()) && StringUtils.hasText(mpn));
        if (result.isSuffixCleaned()) {
            int diffIdx = findSuffixStart(originalMpn, result.getNormalizedMpn());
            result.setRemovedSuffix(diffIdx >= 0 ? originalMpn.substring(diffIdx) : "");
        }

        if (StringUtils.hasText(mfrName)) {
            String upper = mfrName.strip().toUpperCase();
            result.setNormalizedMfr(normalizeMfr(mfrName));
            result.setMfrAliasApplied(!upper.equals(result.getNormalizedMfr()));
        }

        return result;
    }

    private String applySuffixRules(String mpn, String manufacturerCode) {
        // 先尝试指定制造商的规则
        if (StringUtils.hasText(manufacturerCode)) {
            List<Pattern> mfrPatterns = suffixPatterns.get(manufacturerCode.toUpperCase());
            if (mfrPatterns != null) {
                for (Pattern p : mfrPatterns) {
                    Matcher m = p.matcher(mpn);
                    if (m.find()) {
                        return mpn.substring(0, m.start());
                    }
                }
            }
        }

        // 再尝试通用规则
        for (Pattern p : genericPatterns) {
            Matcher m = p.matcher(mpn);
            if (m.find()) {
                return mpn.substring(0, m.start());
            }
        }

        return mpn;
    }

    private int findSuffixStart(String original, String cleaned) {
        if (original.startsWith(cleaned)) {
            return cleaned.length();
        }
        return -1;
    }

    @Data
    public static class NormResult {
        private String normalizedMpn;
        private String normalizedMfr;
        private boolean suffixCleaned;
        private boolean mfrAliasApplied;
        private String removedSuffix;
    }
}
