package com.richard.fyoung.bom.enhance.param;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.customerwork.capability.typesafe.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JevMaterialClassifierTest {

    private SystemOneClient client;
    private LlmMaterialClassifier llmFallback;
    private JevCircuitBreaker breaker;
    private BomProperties bomProperties;
    private JevMaterialClassifier classifier;

    @BeforeEach
    void setUp() {
        client = mock(SystemOneClient.class);
        llmFallback = mock(LlmMaterialClassifier.class);
        breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        bomProperties = new BomProperties();
        bomProperties.getJev().setEnabled(true);
        bomProperties.getJev().setTimeoutMs(5000);
        bomProperties.getJev().setMinConfidence(0.6);
        bomProperties.getJev().setBatchSize(5);

        classifier = new JevMaterialClassifier(client, llmFallback, breaker, bomProperties);
    }

    private ClassificationRequest buildReq(String id, String desc, Map<String, String> candidates) {
        return ClassificationRequest.builder()
                .extRowId(id).description(desc).wrapper("0603")
                .l4Candidates(candidates).build();
    }

    @Test
    void emptyInput_returnsEmpty() {
        assertTrue(classifier.classifyBatch(List.of()).isEmpty());
        assertTrue(classifier.classifyBatch(null).isEmpty());
    }

    @Test
    void happyPath_singleRow() {
        Map<String, String> cands = Map.of("1210A1", "MLCC-片式多层陶瓷电容器", "1210A2", "钽电容");
        ClassificationRequest req = buildReq("row1", "100nF 50V X7R 0603", cands);

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l4_row1", new SystemOneAnswer.Choice("1210A1", 0.92)), 80);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals(1, results.size());
        ClassificationResult cr = results.get(0);
        assertEquals("1210A1", cr.getLevel4Code());
        assertTrue(cr.isComponent());
        assertEquals("JEV", cr.getClassificationSource());
        assertEquals(0.92, cr.getL4Confidence(), 0.01);
    }

    @Test
    void noneChoice_notComponent() {
        Map<String, String> cands = Map.of("1210A1", "MLCC");
        ClassificationRequest req = buildReq("row1", "tape roll", cands);

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l4_row1", new SystemOneAnswer.Choice("none", 0.85)), 80);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isComponent());
        assertEquals("none", results.get(0).getLevel4Code());
    }

    @Test
    void lowConfidence_notComponent() {
        Map<String, String> cands = Map.of("1210A1", "MLCC");
        ClassificationRequest req = buildReq("row1", "maybe capacitor", cands);

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l4_row1", new SystemOneAnswer.Choice("1210A1", 0.3)), 80);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isComponent());
    }

    @Test
    void invalidL4NotInCandidates_treatedAsNone() {
        Map<String, String> cands = Map.of("1210A1", "MLCC");
        ClassificationRequest req = buildReq("row1", "resistor 10k", cands);

        SystemOneResult result = new SystemOneResult("jev-1.0",
                Map.of("l4_row1", new SystemOneAnswer.Choice("INVALID_CODE", 0.9)), 80);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isComponent());
        assertEquals("none", results.get(0).getLevel4Code());
    }

    @Test
    void missingAnswer_notComponent() {
        Map<String, String> cands = Map.of("1210A1", "MLCC");
        ClassificationRequest req = buildReq("row1", "test", cands);

        SystemOneResult result = new SystemOneResult("jev-1.0", Map.of(), 80);
        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.just(result));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals(1, results.size());
        assertFalse(results.get(0).isComponent());
        assertEquals(0, results.get(0).getL4Confidence());
    }

    @Test
    void jevDisabled_fallsBackToLlm() {
        bomProperties.getJev().setEnabled(false);
        ClassificationRequest req = buildReq("row1", "100nF", Map.of("A1", "MLCC"));

        ClassificationResult llmResult = ClassificationResult.builder()
                .extRowId("row1").level4Code("A1").isComponent(true)
                .classificationSource("LLM").l4Confidence(0.8)
                .normAttrs(Map.of()).missingHard(List.of()).build();
        when(llmFallback.classifyBatch(anyList())).thenReturn(List.of(llmResult));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals("LLM", results.get(0).getClassificationSource());
        verify(client, never()).ask(anyString(), anyMap(), any());
    }

    @Test
    void jevThrows_fallsBackToLlm() {
        ClassificationRequest req = buildReq("row1", "100nF", Map.of("A1", "MLCC"));

        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenThrow(new RuntimeException("timeout"));

        ClassificationResult llmResult = ClassificationResult.builder()
                .extRowId("row1").level4Code("A1").isComponent(true)
                .classificationSource("LLM").l4Confidence(0.8)
                .normAttrs(Map.of()).missingHard(List.of()).build();
        when(llmFallback.classifyBatch(anyList())).thenReturn(List.of(llmResult));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals("LLM", results.get(0).getClassificationSource());
    }

    @Test
    void circuitBreakerOpen_fallsBackToLlm() {
        // Trip the circuit breaker
        for (int i = 0; i < 3; i++) breaker.onFailure();

        ClassificationRequest req = buildReq("row1", "100nF", Map.of("A1", "MLCC"));

        ClassificationResult llmResult = ClassificationResult.builder()
                .extRowId("row1").level4Code("A1").isComponent(true)
                .classificationSource("LLM").l4Confidence(0.8)
                .normAttrs(Map.of()).missingHard(List.of()).build();
        when(llmFallback.classifyBatch(anyList())).thenReturn(List.of(llmResult));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals("LLM", results.get(0).getClassificationSource());
        verify(client, never()).ask(anyString(), anyMap(), any());
    }

    @Test
    void batchSplit_multipleRequests() {
        bomProperties.getJev().setBatchSize(2);

        List<ClassificationRequest> requests = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            requests.add(buildReq("r" + i, "part " + i, Map.of("A1", "MLCC")));
        }

        Map<String, SystemOneAnswer> batch1 = Map.of(
                "l4_r0", new SystemOneAnswer.Choice("A1", 0.9),
                "l4_r1", new SystemOneAnswer.Choice("A1", 0.85));
        Map<String, SystemOneAnswer> batch2 = Map.of(
                "l4_r2", new SystemOneAnswer.Choice("A1", 0.88));

        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenReturn(Mono.just(new SystemOneResult("jev", batch1, 100)))
                .thenReturn(Mono.just(new SystemOneResult("jev", batch2, 100)));

        List<ClassificationResult> results = classifier.classifyBatch(requests);

        assertEquals(3, results.size());
        assertTrue(results.stream().allMatch(ClassificationResult::isComponent));
        verify(client, times(2)).ask(anyString(), anyMap(), any());
    }

    @Test
    void nullJevResult_throws_fallsBackToLlm() {
        ClassificationRequest req = buildReq("row1", "100nF", Map.of("A1", "MLCC"));

        when(client.ask(anyString(), anyMap(), any(Duration.class))).thenReturn(Mono.empty());

        ClassificationResult llmResult = ClassificationResult.builder()
                .extRowId("row1").level4Code("A1").isComponent(true)
                .classificationSource("LLM").l4Confidence(0.8)
                .normAttrs(Map.of()).missingHard(List.of()).build();
        when(llmFallback.classifyBatch(anyList())).thenReturn(List.of(llmResult));

        List<ClassificationResult> results = classifier.classifyBatch(List.of(req));

        assertEquals("LLM", results.get(0).getClassificationSource());
    }
}
