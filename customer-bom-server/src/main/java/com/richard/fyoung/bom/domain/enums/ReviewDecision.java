package com.richard.fyoung.bom.domain.enums;

/**
 * 审核决策（对应 bom_review_line.decision、bom_match_result.review_decision）。
 */
public enum ReviewDecision {
    /** 确认：采用系统推荐的主料 */
    CONFIRM,
    /** 改选：采用候选料号 2 */
    PICK_2,
    /** 改选：采用候选料号 3 */
    PICK_3,
    /** 指定：人工指定料号（必须填写指定料号） */
    SPECIFY,
    /** 驳回：不采用任何推荐，最终料号置空 */
    REJECT,
    /** 无结论：审核人未处理该行 */
    NONE
}
