package com.richard.fyoung.bom.convert;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 客户列 → 标准模板字段的映射结果。
 */
@Data
public class ColumnMappingResult {

    /** 映射来源 */
    private MappingSource source;

    /** 匹配的 bom_column_profile ID（历史模板命中时有值） */
    private Long profileId;

    /**
     * 列映射关系。
     * <ul>
     *   <li>key = 标准模板字段名（如 "客户物料编码", "描述/规格", "制造商名称1" 等）</li>
     *   <li>value = 客户 Excel 中的列名</li>
     * </ul>
     */
    private Map<String, String> mapping;

    /** 客户 Excel 中未被映射到标准字段的列名 */
    private List<String> unmappedColumns;

    /** 表头行号（0-based） */
    private int headerRow;

    /** Sheet 索引 */
    private int sheetIndex;

    /** 整体置信度（0~1） */
    private double confidence;

    /** 列头签名（SHA-1，用于 bom_column_profile 去重） */
    private String headerSignature;

    /** 列映射来源 */
    public enum MappingSource {
        /** 客户表头与标准模板精确匹配（确定性，无需用户确认） */
        STANDARD_TEMPLATE,
        /** 命中历史 bom_column_profile 列映射模板 */
        PROFILE,
        /** AI（LLM）推断 */
        AI,
        /** 用户手动确认 */
        MANUAL
    }
}
