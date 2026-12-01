package com.richard.fyoung.bom.enhance.param;

import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * L4 候选生成器：从分类树（bom_material_category）获取指定 L1 下的全部 L4。
 *
 * <p>重构自 P4 的 Hint 表驱动方案。现在通过 L1 分类结果直接查分类树，
 * 不再依赖 bom_l4_hint 表。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L4CandidateResolver {

    private final MaterialCategoryService categoryService;

    private static final int MAX_CANDIDATES = 50;
    private static final Pattern DESIGNATOR_PREFIX_PATTERN = Pattern.compile("^([A-Za-z]+)");

    /**
     * 根据 L1 编码从分类树获取 L4 候选列表。
     *
     * @param level1Code L1 编码（由 Level1Classifier 提供）
     * @return L4 编码 → L4 名称的映射
     */
    public Map<String, String> resolveByLevel1(String level1Code) {
        if (!StringUtils.hasText(level1Code)) return Map.of();

        Map<String, String> l4s = categoryService.getLevel4ByLevel1(level1Code);
        if (l4s.isEmpty()) {
            log.warn("No L4 candidates found for L1={}", level1Code);
            return Map.of();
        }

        if (l4s.size() <= MAX_CANDIDATES) return l4s;

        Map<String, String> result = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, String> entry : l4s.entrySet()) {
            if (count >= MAX_CANDIDATES) break;
            result.put(entry.getKey(), entry.getValue());
            count++;
        }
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
}
