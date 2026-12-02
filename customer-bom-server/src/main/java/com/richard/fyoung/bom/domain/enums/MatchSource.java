package com.richard.fyoung.bom.domain.enums;

/**
 * 匹配来源（对应设计文档 §7.9 候选排序的来源优先级）。
 * <p>HISTORY / PARAM / KEYWORD 由 Agent 增强层产出；其余来源由现有 BOM 匹配服务返回。</p>
 * <p>括号内数字为排序优先级，数值越小优先级越高。</p>
 */
public enum MatchSource {
    /** 历史确认复用（L0，优先级 1）：命中 bom_match_history 中审核沉淀的结果 */
    HISTORY(1),
    /** 编码映射匹配（L1，优先级 2）：命中客户物料编码映射 */
    MAPPING(2),
    /** MPN 匹配（L2，优先级 3）：按制造商型号精确匹配 */
    MPN(3),
    /** 欧亚 MPN 转换匹配（优先级 4）：欧美/亚洲型号转换后匹配 */
    MPN_EU(4),
    /** AVL 匹配（L3，优先级 5）：命中认可供应商清单 */
    AVL(5),
    /** MPN 归一化匹配（优先级 6）：清理后缀、归一制造商别名后匹配 */
    MPN_NORM(6),
    /** L4 参数匹配（优先级 7）：按四级分类参数硬/软约束匹配 */
    PARAM(7),
    /** MPN 前缀匹配（优先级 8）：按型号前缀模糊匹配 */
    MPN_PREFIX(8),
    /** AVL 未决（优先级 9）：AVL 有线索但未能唯一确定物料 */
    AVL_UNRESOLVED(9),
    /** 关键词匹配（优先级 10）：按描述关键词匹配，可信度最低 */
    KEYWORD(10);

    /** 排序优先级，数值越小越优先 */
    private final int priority;

    MatchSource(int priority) {
        this.priority = priority;
    }

    public int getPriority() {
        return priority;
    }
}
