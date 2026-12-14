package com.richard.fyoung.bom.domain.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

@Data
public class JobDetailResponse {
    private String jobUuid;
    private String status;
    private Map<String, Object> progress;
    private Map<String, Object> stats;
    private String customerCode;
    private String projectNo;
    private String bomType;
    /** 客户版本号 */
    private String custVersionNo;
    /** 备注 */
    private String remark;
    /** 创建时选择的过滤条件（snake_case 键，见 {@link JobOptionsSnapshot#toMap()}） */
    private Map<String, Object> options;
    /** 失败原因（FAILED 时有值） */
    private String errorMessage;
    /** 失败所处步骤（PARSING / MATCHING_DET / MATCHING_PARAM / ASSEMBLING） */
    private String failedStep;
    /** 失败类型（RETRYABLE / NEEDS_FIX / FATAL） */
    private String errorKind;
    /** 失败后已续跑次数 */
    private Integer retryCount;
    /** 当前是否可续跑（前端据此显示「重试」） */
    private boolean retryable;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
