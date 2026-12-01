package com.richard.fyoung.bom.enhance.param;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * L4 分类 + 参数抽取结果。
 */
@Data
@Builder
public class ClassificationResult {

    private String extRowId;

    /** 选中的 L4 编码，"none" 表示无法分类 */
    private String level4Code;

    /** 分类置信度 0~1 */
    private double l4Confidence;

    /** 是否为元器件 */
    private boolean isComponent;

    /** 分类来源：LLM / JEV / DETERMINISTIC */
    private String classificationSource;

    /** 归一化后的属性：attr_code → NormAttr */
    private Map<String, NormAttr> normAttrs;

    /** 缺失的硬约束属性代码列表 */
    private List<String> missingHard;

    /** 关联的 LLM 调用记录 ID（可为 null） */
    private Long llmCallId;

    public boolean isClassified() {
        return level4Code != null && !"none".equals(level4Code) && l4Confidence >= 0.5;
    }
}
