package com.richard.fyoung.bom.client.dto;

import lombok.Data;

@Data
public class TemplateDetectRequest {
    private String fileId;
    private String customerCode;
    private int sheetIndex;
    private int headerRow;
}
