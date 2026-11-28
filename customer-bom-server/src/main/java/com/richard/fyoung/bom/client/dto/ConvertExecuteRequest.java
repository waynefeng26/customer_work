package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ConvertExecuteRequest {
    private String fileId;
    private String customerCode;
    private int sheetIndex;
    private int headerRow;
    private Map<String, String> columnMapping;
    private ConvertOptions options;

    @Data
    public static class ConvertOptions {
        private String dept;
        private List<String> materialStatus;
        private boolean excludeCustomerSupply;
        private boolean excludeLoa;
        private boolean amlMatchBrand;
    }
}
