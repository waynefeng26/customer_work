package com.richard.fyoung.bom.convert;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 客户 Excel 解析结果。
 */
@Data
public class ExcelParseResult {

    /** Sheet 信息列表 */
    private List<SheetInfo> sheets;

    /** 候选表头行（可能有多个候选，按置信度排序） */
    private List<HeaderCandidate> headerCandidates;

    /** 预览数据行（前几行） */
    private List<Map<String, String>> previewRows;

    @Data
    public static class SheetInfo {
        private int index;
        private String name;
        private int rowCount;
    }

    @Data
    public static class HeaderCandidate {
        /** Sheet 索引 */
        private int sheetIndex;
        /** 表头所在行号（0-based） */
        private int headerRow;
        /** 该行的列名列表 */
        private List<String> columns;
        /** 置信度（0~1，越高越可能是真正的表头） */
        private double confidence;
    }
}
