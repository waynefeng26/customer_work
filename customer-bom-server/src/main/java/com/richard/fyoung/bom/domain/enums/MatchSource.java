package com.richard.fyoung.bom.domain.enums;

/**
 * 匹配来源（对应设计文档 §7.9 候选排序的来源优先级）。
 * <p>HISTORY / PARAM / KEYWORD 由 Agent 增强层产出；其余来源由现有 BOM 匹配服务返回。</p>
 */
public enum MatchSource {
    HISTORY(1),
    MAPPING(2),
    MPN(3),
    MPN_EU(4),
    AVL(5),
    MPN_NORM(6),
    PARAM(7),
    MPN_PREFIX(8),
    AVL_UNRESOLVED(9),
    KEYWORD(10);

    private final int priority;

    MatchSource(int priority) {
        this.priority = priority;
    }

    public int getPriority() {
        return priority;
    }
}
