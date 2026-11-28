package com.richard.fyoung.bom.domain.enums;

/**
 * 风险等级（对应设计文档 §7.10）。
 */
public enum RiskLevel {
    GREEN(1),
    YELLOW(2),
    ORANGE(3),
    RED(4),
    GRAY(5);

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
