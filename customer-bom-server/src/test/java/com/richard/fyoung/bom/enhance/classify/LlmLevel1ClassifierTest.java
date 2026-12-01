package com.richard.fyoung.bom.enhance.classify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import com.richard.fyoung.bom.enhance.param.ClassificationRequest;
import com.richard.fyoung.bom.llm.BomModelGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmLevel1ClassifierTest {

    private BomModelGateway modelGateway;
    private MaterialCategoryService categoryService;
    private BomProperties bomProperties;
    private LlmLevel1Classifier classifier;

    @BeforeEach
    void setUp() {
        modelGateway = mock(BomModelGateway.class);
        categoryService = mock(MaterialCategoryService.class);
        bomProperties = new BomProperties();

        when(categoryService.getLevel1Options()).thenReturn(Map.of(
                "11", "电阻", "12", "电容"));
        when(categoryService.isInScope("11")).thenReturn(true);
        when(categoryService.isInScope("12")).thenReturn(true);

        classifier = new LlmLevel1Classifier(modelGateway, categoryService, bomProperties, new ObjectMapper());
    }

    @Test
    void emptyInput_returnsEmpty() {
        assertTrue(classifier.classifyLevel1Batch(List.of()).isEmpty());
        assertTrue(classifier.classifyLevel1Batch(null).isEmpty());
    }

    @Test
    void parseResponse_validJson() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("100nF").build();

        String json = "{\"items\":[{\"key_id\":\"row1\",\"level1_code\":\"12\",\"confidence\":0.95}]}";
        List<Level1Result> results = classifier.parseResponse(json, List.of(req));

        assertEquals(1, results.size());
        assertEquals("12", results.get(0).getLevel1Code());
        assertEquals("电容", results.get(0).getLevel1Name());
        assertTrue(results.get(0).isInScope());
        assertEquals("LLM", results.get(0).getSource());
    }

    @Test
    void parseResponse_unknownCode() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("tape").build();

        String json = "{\"items\":[{\"key_id\":\"row1\",\"level1_code\":\"unknown\",\"confidence\":0.5}]}";
        List<Level1Result> results = classifier.parseResponse(json, List.of(req));

        assertEquals(1, results.size());
        assertNull(results.get(0).getLevel1Code());
        assertFalse(results.get(0).isInScope());
    }

    @Test
    void parseResponse_invalidJson_returnsFallback() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("test").build();

        List<Level1Result> results = classifier.parseResponse("not json at all", List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isInScope());
    }

    @Test
    void parseResponse_missingRow_fillsDefault() {
        List<ClassificationRequest> reqs = List.of(
                ClassificationRequest.builder().extRowId("row1").description("cap").build(),
                ClassificationRequest.builder().extRowId("row2").description("unknown").build());

        String json = "{\"items\":[{\"key_id\":\"row1\",\"level1_code\":\"12\",\"confidence\":0.9}]}";
        List<Level1Result> results = classifier.parseResponse(json, reqs);

        assertEquals(2, results.size());
        assertEquals("12", results.get(0).getLevel1Code());
        assertFalse(results.get(1).isInScope());
    }

    @Test
    void extractJson_jsonBlock() {
        String text = "some text\n```json\n{\"items\":[]}\n```\nmore";
        assertEquals("{\"items\":[]}", LlmLevel1Classifier.extractJson(text));
    }

    @Test
    void extractJson_bareJson() {
        assertEquals("{\"items\":[]}", LlmLevel1Classifier.extractJson("{\"items\":[]}"));
    }

    @Test
    void extractJson_null() {
        assertEquals("{}", LlmLevel1Classifier.extractJson(null));
    }
}
