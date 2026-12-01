package com.richard.fyoung.bom.enhance.param;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 评分后的候选物料。
 */
@Data
@Builder
public class ScoredCandidate {

    private String materialCode;

    /** 总分 0~100 */
    private BigDecimal score;

    /** 等价组编号（1 起，按最高分降序） */
    private int equivGroup;

    /** 制造商编码 */
    private String manufacturerCode;

    /** 制造商名称 */
    private String manufacturerName;

    /** 逐属性对照 JSON：{attr → {customer, material, match}} */
    private Map<String, AttrComparison> attrDiff;

    @Data
    @Builder
    public static class AttrComparison {
        private String customer;
        private String material;
        /** EXACT / MISMATCH / MATERIAL_MISSING / CUSTOMER_MISSING */
        private String match;
    }
}
