package com.richard.fyoung.bom.enhance.param;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LlmMaterialClassifierTest {

    @Test
    void extractJson_jsonBlock() {
        String text = "some text\n```json\n{\"items\":[]}\n```\nmore text";
        assertEquals("{\"items\":[]}", LlmMaterialClassifier.extractJson(text));
    }

    @Test
    void extractJson_codeBlock() {
        String text = "```\n{\"items\":[]}\n```";
        assertEquals("{\"items\":[]}", LlmMaterialClassifier.extractJson(text));
    }

    @Test
    void extractJson_bareJson() {
        String text = "{\"items\":[]}";
        assertEquals("{\"items\":[]}", LlmMaterialClassifier.extractJson(text));
    }

    @Test
    void extractJson_null() {
        assertEquals("{}", LlmMaterialClassifier.extractJson(null));
    }

    @Test
    void extractJson_noJson() {
        assertEquals("{}", LlmMaterialClassifier.extractJson("plain text without json"));
    }
}
