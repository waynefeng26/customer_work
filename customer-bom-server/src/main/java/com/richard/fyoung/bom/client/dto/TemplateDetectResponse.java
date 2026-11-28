package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class TemplateDetectResponse {
    private String templateId;
    private String templateName;
    private Map<String, String> mapping;
    private List<String> unmappedColumns;
    private double confidence;
}
