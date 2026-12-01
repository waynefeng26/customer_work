package com.richard.fyoung.bom.enhance.classify;

import lombok.Builder;
import lombok.Data;

/** L1 分类结果。 */
@Data
@Builder
public class Level1Result {
    private String extRowId;
    /** L1 编码，null 表示未命中任何 L1 */
    private String level1Code;
    private String level1Name;
    private double confidence;
    /** 是否在 BOM 处理范围内 */
    private boolean inScope;
    /** 分类来源：JEV / LLM */
    private String source;
}
