package com.richard.fyoung.bom.enhance.classify;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import com.richard.fyoung.bom.enhance.param.ClassificationRequest;
import com.richard.fyoung.customerwork.capability.typesafe.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JevLevel1ClassifierTest {

    private SystemOneClient client;
    private LlmLevel1Classifier llmFallback;
    private JevCircuitBreaker breaker;
    private BomProperties bomProperties;
    private MaterialCategoryService categoryService;
    private JevLevel1Classifier classifier;

    @BeforeEach
    void setUp() {
        client = mock(SystemOneClient.class);
        llmFallback = mock(LlmLevel1Classifier.class);
        breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        bomProperties = new BomProperties();
        bomProperties.getJev().setEnabled(true);
        bomProperties.getJev().setTimeoutMs(5000);
        bomProperties.getJev().setMinConfidence(0.6);
        bomProperties.getJev().setBatchSize(5);

        categoryService = mock(MaterialCategoryService.class);
        when(categoryService.getLevel1Options()).thenReturn(Map.of(
                "11", "电阻", "12", "电容", "13", "电感"));
        when(categoryService.isInScope("11")).thenReturn(true);
        when(categoryService.isInScope("12")).thenReturn(true);
        when(categoryService.isInScope("13")).thenReturn(true);

        classifier = new JevLevel1Classifier(client, llmFallback, breaker, bomProperties, categoryService);
    }

    @Test
    void emptyInput_returnsEmpty() {
        assertTrue(classifier.classifyLevel1Batch(List.of()).isEmpty());
        assertTrue(classifier.classifyLevel1Batch(null).isEmpty());
    }

    @Test
    void happyPath_singleRow() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("100nF 0603").wrapper("0603").build();

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l1_row1", new SystemOneAnswer.Choice("12", 0.95)), 100);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<Level1Result> results = classifier.classifyLevel1Batch(List.of(req));

        assertEquals(1, results.size());
        Level1Result r = results.get(0);
        assertEquals("row1", r.getExtRowId());
        assertEquals("12", r.getLevel1Code());
        assertEquals("电容", r.getLevel1Name());
        assertEquals(0.95, r.getConfidence(), 0.01);
        assertTrue(r.isInScope());
        assertEquals("JEV", r.getSource());
    }

    @Test
    void lowConfidence_notInScope() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("unknown material").build();

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l1_row1", new SystemOneAnswer.Choice("11", 0.3)), 100);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<Level1Result> results = classifier.classifyLevel1Batch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isInScope());
    }

    @Test
    void unknownChoice_notInScope() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("tape").build();

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l1_row1", new SystemOneAnswer.Choice("unknown", 0.9)), 100);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<Level1Result> results = classifier.classifyLevel1Batch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isInScope());
        assertNull(results.get(0).getLevel1Code());
    }

    @Test
    void missingAnswer_notInScope() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("test").build();

        SystemOneResult result = new SystemOneResult("jev-1.0", Map.of(), 100);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<Level1Result> results = classifier.classifyLevel1Batch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isInScope());
    }

    @Test
    void jevDisabled_fallsBackToLlm() {
        bomProperties.getJev().setEnabled(false);
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("100nF").build();

        Level1Result llmResult = Level1Result.builder()
                .extRowId("row1").level1Code("12").inScope(true).source("LLM").build();
        when(llmFallback.classifyLevel1Batch(anyList())).thenReturn(List.of(llmResult));

        List<Level1Result> results = classifier.classifyLevel1Batch(List.of(req));

        assertEquals(1, results.size());
        assertEquals("LLM", results.get(0).getSource());
        verify(client, never()).ask(anyString(), anyMap(), any());
    }

    @Test
    void jevThrows_fallsBackToLlm() {
        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("100nF").build();

        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenThrow(new RuntimeException("network error"));

        Level1Result llmResult = Level1Result.builder()
                .extRowId("row1").level1Code("12").inScope(true).source("LLM").build();
        when(llmFallback.classifyLevel1Batch(anyList())).thenReturn(List.of(llmResult));

        List<Level1Result> results = classifier.classifyLevel1Batch(List.of(req));

        assertEquals(1, results.size());
        assertEquals("LLM", results.get(0).getSource());
    }

    @Test
    void batchSplit_multipleRequests() {
        bomProperties.getJev().setBatchSize(2);

        List<ClassificationRequest> requests = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            requests.add(ClassificationRequest.builder()
                    .extRowId("r" + i).description("part " + i).build());
        }

        Map<String, SystemOneAnswer> batch1 = Map.of(
                "l1_r0", new SystemOneAnswer.Choice("11", 0.9),
                "l1_r1", new SystemOneAnswer.Choice("12", 0.85));
        Map<String, SystemOneAnswer> batch2 = Map.of(
                "l1_r2", new SystemOneAnswer.Choice("13", 0.88));

        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenReturn(Mono.just(new SystemOneResult("jev", batch1, 100)))
                .thenReturn(Mono.just(new SystemOneResult("jev", batch2, 100)));

        List<Level1Result> results = classifier.classifyLevel1Batch(requests);

        assertEquals(3, results.size());
        assertEquals("11", results.get(0).getLevel1Code());
        assertEquals("12", results.get(1).getLevel1Code());
        assertEquals("13", results.get(2).getLevel1Code());
        verify(client, times(2)).ask(anyString(), anyMap(), any());
    }
}
