package com.richard.fyoung.bom.domain.enums;

/**
 * 风险等级（对应设计文档 §7.10，对应 bom_match_result.risk_level）。
 * <p>括号内数字为严重度，数值越大越严重；GRAY 表示未匹配，严重度最高。</p>
 */
public enum RiskLevel {
    /** 绿色（严重度 1）：确定性命中或校验通过，可直接采用 */
    GREEN(1),
    /** 黄色（严重度 2）：低风险，建议抽查（如历史描述匹配、参数硬约束全一致） */
    YELLOW(2),
    /** 橙色（严重度 3）：中风险，需重点审核（如软约束不一致、缺少硬约束、等价组接近） */
    ORANGE(3),
    /** 红色（严重度 4）：高风险，存在硬属性冲突 */
    RED(4),
    /** 灰色（严重度 5）：未匹配，需人工处理 */
    GRAY(5);

    /** 严重度，数值越大越严重 */
    private final int severity;

    RiskLevel(int severity) {
        this.severity = severity;
    }

    public int getSeverity() {
        return severity;
    }

    /** 取两个等级中更严重的 */
    public RiskLevel worse(RiskLevel other) {
        return this.severity >= other.severity ? this : other;
    }
}
