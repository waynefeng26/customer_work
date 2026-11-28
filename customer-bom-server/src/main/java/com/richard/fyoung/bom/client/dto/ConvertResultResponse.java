package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ConvertResultResponse {
    private int totalRows;
    private int matchedRows;
    private int unmatchedRows;
    private Map<String, Integer> stats;
    private List<MatchedItem> matchedItems;
    private List<UnmatchedItem> unmatchedItems;

    @Data
    public static class MatchedItem {
        private String rowId;
        private String materialCode;
        private String source;
        private String major;
        private Map<String, Object> detail;
    }

    @Data
    public static class UnmatchedItem {
        private String rowId;
        private String custMaterialNo;
        private String description;
        private String wrapper;
        private String mpn;
        private String mfrName;
        private String designatorPrefix;
        private String materialRank;
    }
}
