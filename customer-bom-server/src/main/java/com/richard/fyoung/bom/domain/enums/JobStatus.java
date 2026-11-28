package com.richard.fyoung.bom.domain.enums;

/**
 * 任务状态（对应设计文档 §4.1）。
 */
public enum JobStatus {
    CREATED,
    PARSING,
    PARSED,
    MAPPING,
    MAPPING_PENDING,
    NORMALIZING,
    MATCHING_DET,
    MATCHING_PARAM,
    ADJUDICATING,
    ASSEMBLING,
    REVIEW_READY,
    REVIEW_PROCESSING,
    COMPLETED,
    FAILED,
    CANCELLED;

    /** 是否为 worker 自动推进的步骤（非等待用户操作） */
    public boolean isWorkerStep() {
        return switch (this) {
            case PARSING, MAPPING, NORMALIZING, MATCHING_DET, MATCHING_PARAM,
                 ADJUDICATING, ASSEMBLING, REVIEW_PROCESSING -> true;
            default -> false;
        };
    }

    /** 是否为终态 */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
