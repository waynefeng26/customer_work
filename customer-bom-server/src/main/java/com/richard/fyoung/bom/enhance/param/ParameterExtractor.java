package com.richard.fyoung.bom.enhance.param;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomAttrUnitPairDO;
import com.richard.fyoung.bom.domain.entity.BomL4MatchProfileDO;
import com.richard.fyoung.bom.domain.entity.BomValueAliasDO;
import com.richard.fyoung.bom.mapper.BomAttrUnitPairMapper;
import com.richard.fyoung.bom.mapper.BomValueAliasMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 参数抽取器：从物料描述中提取归一化参数。
 * <p>两层策略：确定性正则（优先，~70% 覆盖率）→ LLM 结果补充。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ParameterExtractor {

    private final BomAttrUnitPairMapper pairMapper;
    private final BomValueAliasMapper aliasMapper;
    private final ObjectMapper objectMapper;

    // ==================== SI 前缀乘数 ====================
    static final Map<String, BigDecimal> SI_MULTIPLIERS = Map.ofEntries(
            Map.entry("p", new BigDecimal("1e-12")),
            Map.entry("n", new BigDecimal("1e-9")),
            Map.entry("u", new BigDecimal("1e-6")),
            Map.entry("μ", new BigDecimal("1e-6")),
            Map.entry("m", new BigDecimal("1e-3")),
            Map.entry("", BigDecimal.ONE),
            Map.entry("k", new BigDecimal("1e3")),
            Map.entry("K", new BigDecimal("1e3")),
            Map.entry("M", new BigDecimal("1e6")),
            Map.entry("G", new BigDecimal("1e9"))
    );

    // ==================== 量纲 → 基准单位符号 ====================
    static final Map<String, String> BASE_UNITS = Map.of(
            "CAPACITANCE", "F",
            "RESISTANCE", "Ω",
            "VOLTAGE", "V",
            "CURRENT", "A",
            "POWER", "W",
            "INDUCTANCE", "H",
            "FREQUENCY", "Hz"
    );

    // ==================== 正则模式 ====================

    /** 电容：100nF, 4.7uF, 100pF, 0.1μF */
    static final Pattern CAP_PATTERN = Pattern.compile(
            "(\\d+\\.?\\d*)\\s*(p|n|u|μ|m|)?F\\b", Pattern.CASE_INSENSITIVE);

    /** 电阻：4.7kΩ, 10Ω, 100MΩ, 4K7, 4R7 */
    static final Pattern RES_PATTERN = Pattern.compile(
            "(\\d+\\.?\\d*)\\s*(m|k|K|M|G|)?[ΩΩR]\\b");

    /** 电阻 R/K/M 小数点写法：4K7=4.7k, 4R7=4.7, 10R=10 */
    static final Pattern RES_DECIMAL_PATTERN = Pattern.compile(
            "(\\d+)([RKM])(\\d+)");

    /** 电压：50V, 3.3kV, 100mV */
    static final Pattern VOLT_PATTERN = Pattern.compile(
            "(\\d+\\.?\\d*)\\s*(m|k|K|)?V\\b");

    /** 功率（分数）：1/4W, 1/8W */
    static final Pattern POWER_FRAC_PATTERN = Pattern.compile(
            "(\\d+)/(\\d+)\\s*W\\b");

    /** 功率（小数）：0.25W, 100mW */
    static final Pattern POWER_DEC_PATTERN = Pattern.compile(
            "(\\d+\\.?\\d*)\\s*(m|)?W\\b");

    /** 公差：±10%, ±5%, ±1%, ±0.5% */
    static final Pattern TOLERANCE_PATTERN = Pattern.compile(
            "[±]\\s*(\\d+\\.?\\d*)\\s*%");

    /** 封装：0402, 0603, 0805, 1206 或 3 位补 0 (805→0805) */
    static final Pattern ENCAP_PATTERN = Pattern.compile(
            "\\b(\\d{4})\\b|\\b(\\d{3})\\b");

    /** 温度特性代码 */
    static final Set<String> TEMP_CODES = Set.of(
            "C0G", "NP0", "NPO", "X5R", "X7R", "X7S", "X8R",
            "Y5V", "Z5U", "X8L", "X6S", "X5S");

    static final Pattern TEMP_PATTERN = Pattern.compile(
            "\\b(" + String.join("|", TEMP_CODES) + ")\\b", Pattern.CASE_INSENSITIVE);

    /**
     * 从描述中确定性提取参数。
     *
     * @param description 描述/规格文本
     * @param wrapper     封装
     * @return 属性代码 → NormAttr 映射
     */
    public Map<String, NormAttr> extractDeterministic(String description, String wrapper) {
        Map<String, NormAttr> result = new LinkedHashMap<>();
        String text = (description != null ? description : "") + " " + (wrapper != null ? wrapper : "");

        // 电容
        Matcher m = CAP_PATTERN.matcher(text);
        if (m.find()) {
            BigDecimal value = parseSiValue(m.group(1), m.group(2), "F");
            result.put("capacity", NormAttr.ofNumeric("capacity", m.group(), value, "F", "REGEX"));
        }

        // 电阻 (标准形式)
        if (!result.containsKey("resistance")) {
            m = RES_PATTERN.matcher(text);
            if (m.find()) {
                String prefix = m.group(2) != null ? m.group(2) : "";
                BigDecimal value = parseSiValue(m.group(1), prefix, "Ω");
                result.put("resistance", NormAttr.ofNumeric("resistance", m.group(), value, "Ω", "REGEX"));
            }
        }

        // 电阻 (R/K/M 小数点)
        if (!result.containsKey("resistance")) {
            m = RES_DECIMAL_PATTERN.matcher(text);
            if (m.find()) {
                BigDecimal value = parseRkmDecimal(m.group(1), m.group(2), m.group(3));
                result.put("resistance", NormAttr.ofNumeric("resistance", m.group(), value, "Ω", "REGEX"));
            }
        }

        // 电压
        m = VOLT_PATTERN.matcher(text);
        if (m.find()) {
            BigDecimal value = parseSiValue(m.group(1), m.group(2), "V");
            result.put("voltage", NormAttr.ofNumeric("voltage", m.group(), value, "V", "REGEX"));
        }

        // 功率 (分数)
        m = POWER_FRAC_PATTERN.matcher(text);
        if (m.find()) {
            BigDecimal num = new BigDecimal(m.group(1));
            BigDecimal den = new BigDecimal(m.group(2));
            BigDecimal value = num.divide(den, MathContext.DECIMAL64);
            result.put("power", NormAttr.ofNumeric("power", m.group(), value, "W", "REGEX"));
        } else {
            m = POWER_DEC_PATTERN.matcher(text);
            if (m.find()) {
                BigDecimal value = parseSiValue(m.group(1), m.group(2), "W");
                result.put("power", NormAttr.ofNumeric("power", m.group(), value, "W", "REGEX"));
            }
        }

        // 公差
        m = TOLERANCE_PATTERN.matcher(text);
        if (m.find()) {
            String percentStr = m.group(1);
            String code = tolerancePercentToCode(percentStr);
            result.put("tolerance", NormAttr.ofText("tolerance", "±" + percentStr + "%",
                    code != null ? code : percentStr + "%", code != null ? "ALIAS" : "REGEX"));
        }

        // 封装
        m = ENCAP_PATTERN.matcher(text);
        if (m.find()) {
            String enc = m.group(1) != null ? m.group(1) : padEncapsulation(m.group(2));
            result.put("encapsulation", NormAttr.ofText("encapsulation", m.group(), enc, "REGEX"));
        }

        // 温度特性
        m = TEMP_PATTERN.matcher(text);
        if (m.find()) {
            String code = m.group(1).toUpperCase();
            if ("NPO".equals(code)) code = "NP0";
            result.put("temperatureCharacteristic",
                    NormAttr.ofText("temperatureCharacteristic", m.group(), code, "REGEX"));
        }

        return result;
    }

    /**
     * 合并确定性结果和 LLM 结果：确定性优先，LLM 补充缺失的属性。
     */
    public Map<String, NormAttr> mergeWithLlm(Map<String, NormAttr> deterministic,
                                                Map<String, NormAttr> llmAttrs) {
        Map<String, NormAttr> merged = new LinkedHashMap<>(deterministic);
        if (llmAttrs != null) {
            llmAttrs.forEach(merged::putIfAbsent);
        }
        return merged;
    }

    /**
     * 识别缺失的硬约束属性。
     */
    public List<String> findMissingHard(Map<String, NormAttr> attrs, BomL4MatchProfileDO profile) {
        if (profile == null || profile.getHardAttrs() == null) return List.of();
        List<String> hardAttrs = parseJsonArray(profile.getHardAttrs());
        List<String> missing = new ArrayList<>();
        for (String attr : hardAttrs) {
            if (!attrs.containsKey(attr)) {
                missing.add(attr);
            }
        }
        return missing;
    }

    // ==================== 工具方法 ====================

    static BigDecimal parseSiValue(String number, String prefix, String baseUnit) {
        BigDecimal value = new BigDecimal(number);
        if (prefix == null || prefix.isEmpty()) return value;
        BigDecimal multiplier = SI_MULTIPLIERS.get(prefix);
        return multiplier != null ? value.multiply(multiplier) : value;
    }

    static BigDecimal parseRkmDecimal(String intPart, String letter, String fracPart) {
        BigDecimal value = new BigDecimal(intPart + "." + fracPart);
        return switch (letter.toUpperCase()) {
            case "K" -> value.multiply(new BigDecimal("1e3"));
            case "M" -> value.multiply(new BigDecimal("1e6"));
            default -> value; // R
        };
    }

    static String padEncapsulation(String threeDigit) {
        if (threeDigit != null && threeDigit.length() == 3) {
            return "0" + threeDigit;
        }
        return threeDigit;
    }

    static String tolerancePercentToCode(String percentStr) {
        return switch (percentStr) {
            case "0.1" -> "B";
            case "0.25" -> "C";
            case "0.5" -> "D";
            case "1" -> "F";
            case "2" -> "G";
            case "5" -> "J";
            case "10" -> "K";
            case "20" -> "M";
            default -> null;
        };
    }

    private List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }
}
