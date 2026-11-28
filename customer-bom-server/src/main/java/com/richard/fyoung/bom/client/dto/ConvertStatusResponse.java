package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.Map;

@Data
public class ConvertStatusResponse {
    private String extJobId;
    /** 现有服务的任务状态 */
    private String status;
    private Map<String, Object> progress;
    private String errorMessage;
}
