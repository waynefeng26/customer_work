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
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
