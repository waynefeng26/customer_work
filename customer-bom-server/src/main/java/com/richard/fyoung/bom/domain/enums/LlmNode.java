package com.richard.fyoung.bom.domain.enums;

/**
 * LLM 调用节点（对应 bom_llm_call.node）。
 */
public enum LlmNode {
    /** 列映射推断：推断客户 Excel 列与标准模板字段的对应关系 */
    COLUMN_MAPPING,
    /** L4 判定与参数抽取：判定物料所属四级分类并抽取参数 */
    L4_PARAM,
    /** 候选裁决：在多个候选中做取舍 */
    ADJUDICATE,
    /** 风险说明：为匹配结果生成风险原因文字说明 */
    EXPLAIN,
    /** 离线回填：夜间批量回填物料归一化参数（material_param_norm.source=LLM_BACKFILL） */
    OFFLINE_BACKFILL,
    /** JEV 一级分类：两阶段分类的第一阶段，判定物料所属 L1 大类 */
    JEV_L1_CLASSIFY,
    /** JEV 四级分类：两阶段分类的第二阶段，在 L1 范围内判定 L4 分类 */
    JEV_L4_CLASSIFY
}
