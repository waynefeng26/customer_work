package com.richard.fyoung.bom.enhance.param;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 归一化后的单个属性值。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NormAttr {

    /** 属性代码 */
    private String attrCode;

    /** 原始文本值，如 "100nF"、"X7R" */
    private String sourceText;

    /** 归一化后的文本值（文本型属性），如 "0805"、"K" */
    private String normText;

    /** 归一化后的数值（换算到基准单位），如 1e-7 (F) */
    private BigDecimal normNumber;

    /** 基准单位，如 "F"、"V"、"Ω" */
    private String baseUnit;

    /** 抽取方法：REGEX / ALIAS / LLM */
    private String extractionMethod;

    public boolean isNumeric() {
        return normNumber != null;
    }

    public static NormAttr ofNumeric(String attrCode, String sourceText, BigDecimal normNumber,
                                      String baseUnit, String method) {
        return NormAttr.builder().attrCode(attrCode).sourceText(sourceText)
                .normNumber(normNumber).baseUnit(baseUnit).extractionMethod(method).build();
    }

    public static NormAttr ofText(String attrCode, String sourceText, String normText, String method) {
        return NormAttr.builder().attrCode(attrCode).sourceText(sourceText)
                .normText(normText).extractionMethod(method).build();
    }
}
