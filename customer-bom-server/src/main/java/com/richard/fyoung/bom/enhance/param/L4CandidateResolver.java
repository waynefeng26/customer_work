package com.richard.fyoung.bom.enhance.param;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomL4HintDO;
import com.richard.fyoung.bom.domain.entity.BomL4MatchProfileDO;
import com.richard.fyoung.bom.mapper.BomL4HintMapper;
import com.richard.fyoung.bom.mapper.BomL4MatchProfileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * L4 候选生成器：从位号前缀和描述关键词中生成 L4 候选列表。
 *
 * <p>逻辑（对齐设计文档 §7.8）：
 * 1. 位号前缀命中 bom_l4_hint(PREFIX) → 集合 A
 * 2. 描述+名称+封装命中 bom_l4_hint(KEYWORD) → 集合 B
 * 3. 候选 = A ∩ B（非空时），否则 A ∪ B
 * 4. 按优先级取前 10</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L4CandidateResolver {

    private final BomL4HintMapper hintMapper;
    private final BomL4MatchProfileMapper profileMapper;
    private final ObjectMapper objectMapper;

    private static final int MAX_CANDIDATES = 10;
    private static final Pattern DESIGNATOR_PREFIX_PATTERN = Pattern.compile("^([A-Za-z]+)");

    /**
     * 解析 L4 候选列表。
     *
     * @param designatorPrefix 位号前缀，如 R, C, U（可为 null）
     * @param description      描述/规格
     * @param custMaterialName 客户物料名称
     * @param wrapper          封装
     * @return L4 编码 → L4 名称/编码 的映射（≤10 个）
     */
    public Map<String, String> resolve(String designatorPrefix, String description,
                                        String custMaterialName, String wrapper) {
        // 1. PREFIX hints
        Set<String> prefixCodes = resolveByPrefix(designatorPrefix);

        // 2. KEYWORD hints
        String fullText = joinTexts(description, custMaterialName, wrapper);
        Set<String> keywordCodes = resolveByKeyword(fullText);

        // 3. 交集优先，回退并集
        Set<String> combined;
        if (!prefixCodes.isEmpty() && !keywordCodes.isEmpty()) {
            combined = new LinkedHashSet<>(prefixCodes);
            combined.retainAll(keywordCodes);
            if (combined.isEmpty()) {
                combined = new LinkedHashSet<>(prefixCodes);
                combined.addAll(keywordCodes);
            }
        } else {
            combined = new LinkedHashSet<>(prefixCodes);
            combined.addAll(keywordCodes);
        }

        // 4. 限制数量
        Map<String, String> result = new LinkedHashMap<>();
        int count = 0;
        for (String code : combined) {
            if (count >= MAX_CANDIDATES) break;
            result.put(code, code);
            count++;
        }

        // 尝试用 profile 表补充名称
        enrichWithProfileNames(result);

        return result;
    }

    /**
     * 从位号中提取前缀：R1→R, C10→C, U5→U, LED1→LED。
     */
    public static String extractDesignatorPrefix(String tagNum) {
        if (!StringUtils.hasText(tagNum)) return null;
        Matcher m = DESIGNATOR_PREFIX_PATTERN.matcher(tagNum.strip());
        return m.find() ? m.group(1).toUpperCase() : null;
    }

    Set<String> resolveByPrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) return Set.of();

        List<BomL4HintDO> hints = hintMapper.selectList(
                new LambdaQueryWrapper<BomL4HintDO>()
                        .eq(BomL4HintDO::getHintType, "PREFIX")
                        .eq(BomL4HintDO::getPattern, prefix)
                        .orderByAsc(BomL4HintDO::getPriority));

        return extractCodes(hints);
    }

    Set<String> resolveByKeyword(String text) {
        if (!StringUtils.hasText(text)) return Set.of();

        List<BomL4HintDO> hints = hintMapper.selectList(
                new LambdaQueryWrapper<BomL4HintDO>()
                        .eq(BomL4HintDO::getHintType, "KEYWORD")
                        .orderByAsc(BomL4HintDO::getPriority));

        Set<String> codes = new LinkedHashSet<>();
        for (BomL4HintDO hint : hints) {
            try {
                if (Pattern.compile(hint.getPattern()).matcher(text).find()) {
                    codes.addAll(parseJsonArray(hint.getLevel4Codes()));
                }
            } catch (Exception e) {
                log.warn("Invalid keyword regex: {}", hint.getPattern(), e);
            }
        }
        return codes;
    }

    private Set<String> extractCodes(List<BomL4HintDO> hints) {
        Set<String> codes = new LinkedHashSet<>();
        for (BomL4HintDO hint : hints) {
            codes.addAll(parseJsonArray(hint.getLevel4Codes()));
        }
        return codes;
    }

    List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            log.warn("Failed to parse JSON array: {}", json, e);
            return List.of();
        }
    }

    private void enrichWithProfileNames(Map<String, String> candidates) {
        if (candidates.isEmpty()) return;
        List<BomL4MatchProfileDO> profiles = profileMapper.selectBatchIds(candidates.keySet());
        for (BomL4MatchProfileDO p : profiles) {
            candidates.put(p.getLevel4Code(), p.getLevel4Code()
                    + (p.getNote() != null ? " (" + p.getNote() + ")" : ""));
        }
    }

    private static String joinTexts(String... texts) {
        return Arrays.stream(texts)
                .filter(StringUtils::hasText)
                .collect(Collectors.joining(" "));
    }
}
