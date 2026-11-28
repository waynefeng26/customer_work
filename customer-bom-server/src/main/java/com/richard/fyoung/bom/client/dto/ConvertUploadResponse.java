package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ConvertUploadResponse {
    private String fileId;
    private List<SheetInfo> sheets;
    private List<HeaderCandidate> headerCandidates;
    private List<Map<String, String>> previewRows;

    @Data
    public static class SheetInfo {
        private int index;
        private String name;
        private int rowCount;
    }

    @Data
    public static class HeaderCandidate {
        private int sheetIndex;
        private int headerRow;
        private List<String> columns;
        private double confidence;
    }
}
