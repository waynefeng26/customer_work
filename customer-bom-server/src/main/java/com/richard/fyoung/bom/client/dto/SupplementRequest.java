package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.List;

@Data
public class SupplementRequest {
    private List<SupplementItem> supplements;
    private boolean applyFiltering = true;

    @Data
    public static class SupplementItem {
        private String rowId;
        private String matchLevel;
        private List<CandidateItem> candidates;
    }

    @Data
    public static class CandidateItem {
        private String materialCode;
        private String mpn;
        private double confidence;
        private String source;
    }
}
