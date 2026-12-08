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
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
