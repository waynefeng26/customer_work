package com.richard.fyoung.bom.convert;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StandardTemplateFieldsTest {

    @Test
    void matchStandardTemplate_fullMatch() {
        List<String> headers = new ArrayList<>(StandardTemplateFields.ORDERED_LABELS);
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNotNull(result);
        assertEquals(ColumnMappingResult.MappingSource.STANDARD_TEMPLATE, result.getSource());
        assertEquals(1.0, result.getConfidence());
        assertEquals(30, result.getMapping().size());
        assertTrue(result.getUnmappedColumns().isEmpty());
    }

    @Test
    void matchStandardTemplate_caseInsensitiveAndTrimmed() {
        List<String> headers = List.of("客户物料编码", " 描述/规格 ", "封装", "位号", "数量",
            "单位", "制造商名称1", "制造商物料编码1");
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNotNull(result);
        assertTrue(result.getMapping().containsKey("描述/规格"), "key 应为标准标签");
        assertTrue(result.getMapping().containsKey("客户物料编码"));
    }

    @Test
    void matchStandardTemplate_tooFewMatches_returnsNull() {
        List<String> headers = List.of("Part Number", "Qty", "Description");
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNull(result, "英文列头不应命中标准中文模板");
    }

    @Test
    void matchStandardTemplate_withExtraColumns() {
        List<String> headers = new ArrayList<>(StandardTemplateFields.ORDERED_LABELS);
        headers.add("备注");
        headers.add("客户项目编号");
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNotNull(result);
        assertEquals(2, result.getUnmappedColumns().size());
        assertTrue(result.getUnmappedColumns().contains("备注"));
    }

    @Test
    void matchStandardTemplate_nullOrEmpty_returnsNull() {
        assertNull(StandardTemplateFields.matchStandardTemplate(null));
        assertNull(StandardTemplateFields.matchStandardTemplate(List.of()));
    }

    @Test
    void computeSignature_deterministic() {
        List<String> h1 = List.of("Part Number", "Description", "Qty");
        List<String> h2 = List.of("Part Number", "Description", "Qty");
        assertEquals(
            StandardTemplateFields.computeSignature(h1),
            StandardTemplateFields.computeSignature(h2));
    }

    @Test
    void computeSignature_caseInsensitive() {
        List<String> h1 = List.of("Part Number", "Description");
        List<String> h2 = List.of("part number", "description");
        assertEquals(
            StandardTemplateFields.computeSignature(h1),
            StandardTemplateFields.computeSignature(h2));
    }

    @Test
    void computeSignature_differentHeaders_differentSignature() {
        List<String> h1 = List.of("Part Number", "Description");
        List<String> h2 = List.of("Part Number", "Qty");
        assertNotEquals(
            StandardTemplateFields.computeSignature(h1),
            StandardTemplateFields.computeSignature(h2));
    }

    @Test
    void orderedLabels_has30columns() {
        assertEquals(30, StandardTemplateFields.ORDERED_LABELS.size());
    }

    @Test
    void orderedFields_has30fields() {
        assertEquals(30, StandardTemplateFields.ORDERED_FIELDS.size());
        assertEquals("cust_material_no", StandardTemplateFields.ORDERED_FIELDS.get(0));
    }

    @Test
    void fieldToLabel_bidirectionalConsistency() {
        for (var entry : StandardTemplateFields.FIELD_TO_LABEL.entrySet()) {
            String field = entry.getKey();
            String label = entry.getValue();
            assertEquals(field, StandardTemplateFields.LABEL_TO_FIELD.get(
                StandardTemplateFields.normalize(label)));
        }
    }
}
