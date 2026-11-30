package com.richard.fyoung.bom.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ColumnMappingNodeTest {

    @Test
    void extractJson_codeBlock() {
        String llmResponse = "以下是映射结果：\n```json\n{\"mapping\":{\"客户物料编码\":\"Part No.\"},\"confidence\":0.9}\n```\n完成。";
        String json = ColumnMappingNode.extractJson(llmResponse);
        assertNotNull(json);
        assertTrue(json.startsWith("{"));
        assertTrue(json.contains("客户物料编码"));
    }

    @Test
    void extractJson_bareJson() {
        String llmResponse = "{\"mapping\":{\"数量\":\"Qty\"},\"confidence\":0.8}";
        String json = ColumnMappingNode.extractJson(llmResponse);
        assertNotNull(json);
        assertEquals(llmResponse, json);
    }

    @Test
    void extractJson_codeBlockWithoutLanguageTag() {
        String llmResponse = "结果如下：\n```\n{\"mapping\":{},\"confidence\":0.5}\n```";
        String json = ColumnMappingNode.extractJson(llmResponse);
        assertNotNull(json);
        assertTrue(json.contains("mapping"));
    }

    @Test
    void extractJson_noJson_returnsNull() {
        String llmResponse = "我无法识别这个 Excel 的列";
        String json = ColumnMappingNode.extractJson(llmResponse);
        assertNull(json);
    }

    @Test
    void extractJson_jsonWithSurroundingText() {
        String llmResponse = "分析后结果为 {\"mapping\":{\"封装\":\"Package\"},\"confidence\":0.7} 以上。";
        String json = ColumnMappingNode.extractJson(llmResponse);
        assertNotNull(json);
        assertTrue(json.contains("封装"));
    }

    @Test
    void extractJson_null_returnsNull() {
        assertNull(ColumnMappingNode.extractJson(null));
    }
}
