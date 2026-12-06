package com.richard.fyoung.bom.convert;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * 标准 BOM 模板字段定义（30 列）。
 * <p>对齐现有匹配服务的 OEMBOM 导入模板（{@code BmHetBomImportDto} + {@code BmCustomerTemplateDatafield}），
 * 作为列映射的目标字段集合。</p>
 *
 * <h3>职责</h3>
 * <ul>
 *   <li>维护标准字段名 ↔ 模板列标题的双向映射</li>
 *   <li>路径 A 精确匹配：客户 Excel 表头与标准列标题逐一比对</li>
 *   <li>列头签名计算（SHA-1）：用于 {@code bom_column_profile} 去重</li>
 * </ul>
 */
public final class StandardTemplateFields {

    private StandardTemplateFields() {}

    /** 标准字段名 → 模板列标题（有序） */
    public static final Map<String, String> FIELD_TO_LABEL;

    /** 模板列标题（小写去空白）→ 标准字段名，用于精确匹配 */
    public static final Map<String, String> LABEL_TO_FIELD;

    /** 标准列标题的有序列表（写 Excel 时的列顺序） */
    public static final List<String> ORDERED_LABELS;

    /** 标准字段名的有序列表（与 ORDERED_LABELS 一一对应） */
    public static final List<String> ORDERED_FIELDS;

    static {
        Map<String, String> f2l = new LinkedHashMap<>();
        f2l.put("cust_material_no",   "客户物料编码");
        f2l.put("cust_material_name", "客户物料名称");
        f2l.put("description",        "描述/规格");
        f2l.put("wrapper",            "封装");
        f2l.put("tag_num",            "位号");
        f2l.put("num",                "数量");
        f2l.put("unit",               "单位");
        f2l.put("material_rank",      "物料等级");
        f2l.put("board_type",         "板别");
        f2l.put("match_aml",          "强制匹配AML");
        for (int i = 1; i <= 10; i++) {
            f2l.put("mfr_name_" + i, "制造商名称" + i);
            f2l.put("mpn_" + i,      "制造商物料编码" + i);
        }
        FIELD_TO_LABEL = Collections.unmodifiableMap(f2l);
        ORDERED_LABELS = List.copyOf(f2l.values());
        ORDERED_FIELDS = List.copyOf(f2l.keySet());

        Map<String, String> l2f = new LinkedHashMap<>();
        f2l.forEach((field, label) -> l2f.put(normalize(label), field));
        LABEL_TO_FIELD = Collections.unmodifiableMap(l2f);
    }

    /**
     * 路径 A：标准模板精确匹配。
     * <p>将客户 Excel 的列头与标准 30 列标题逐一比对（忽略大小写和首尾空白）。
     * 匹配列数 ≥ 5 时视为命中。</p>
     *
     * @param customerHeaders 客户 Excel 的列头列表
     * @return 匹配结果（null 表示未命中）
     */
    public static ColumnMappingResult matchStandardTemplate(List<String> customerHeaders) {
        if (customerHeaders == null || customerHeaders.isEmpty()) return null;

        Map<String, String> mapping = new LinkedHashMap<>();
        for (String header : customerHeaders) {
            String field = LABEL_TO_FIELD.get(normalize(header));
            if (field != null) {
                String label = FIELD_TO_LABEL.get(field);
                mapping.put(label, header);
            }
        }

        if (mapping.size() < 5) return null;

        ColumnMappingResult result = new ColumnMappingResult();
        result.setSource(ColumnMappingResult.MappingSource.STANDARD_TEMPLATE);
        result.setMapping(mapping);
        result.setConfidence(1.0);
        result.setHeaderSignature(computeSignature(customerHeaders));

        List<String> unmapped = new ArrayList<>();
        for (String header : customerHeaders) {
            if (header != null && !header.isBlank()
                    && LABEL_TO_FIELD.get(normalize(header)) == null) {
                unmapped.add(header);
            }
        }
        result.setUnmappedColumns(unmapped);
        return result;
    }

    /**
     * 计算列头签名：各单元格小写、去空白后用 | 连接取 SHA-1。
     */
    public static String computeSignature(List<String> headers) {
        String joined = headers.stream()
            .map(StandardTemplateFields::normalize)
            .reduce((a, b) -> a + "|" + b)
            .orElse("");
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest(joined.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 标准化：小写 + 去首尾空白 */
    public static String normalize(String s) {
        return s == null ? "" : s.strip().toLowerCase();
    }
}
