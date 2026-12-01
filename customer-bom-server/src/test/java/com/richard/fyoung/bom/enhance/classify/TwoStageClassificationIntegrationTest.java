package com.richard.fyoung.bom.enhance.classify;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.enums.LlmNode;
import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import com.richard.fyoung.bom.enhance.param.*;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.customerwork.capability.typesafe.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 两阶段分类（L1→L4）端到端集成验证。
 * <p>验证 Jev/LLM 组合、降级、熔断、条件装配等整条链路的一致性。</p>
 */
class TwoStageClassificationIntegrationTest {

    private SystemOneClient client;
    private BomProperties bomProperties;
    private MaterialCategoryService categoryService;

    @BeforeEach
    void setUp() {
        client = mock(SystemOneClient.class);
        bomProperties = new BomProperties();
        bomProperties.getJev().setEnabled(true);
        bomProperties.getJev().setTimeoutMs(2000);
        bomProperties.getJev().setMinConfidence(0.5);
        bomProperties.getJev().setBatchSize(20);

        categoryService = mock(MaterialCategoryService.class);
        when(categoryService.getLevel1Options()).thenReturn(new LinkedHashMap<>(Map.of(
                "11", "电阻", "12", "电容", "13", "电感")));
        when(categoryService.isInScope("11")).thenReturn(true);
        when(categoryService.isInScope("12")).thenReturn(true);
        when(categoryService.isInScope("13")).thenReturn(true);
        when(categoryService.isInScope("30")).thenReturn(false);
        when(categoryService.getLevel4ByLevel1("11")).thenReturn(Map.of(
                "1101A1", "片式固定电阻器", "1101A2", "排阻"));
        when(categoryService.getLevel4ByLevel1("12")).thenReturn(Map.of(
                "1201B1", "MLCC"));
    }

    // ==================== 两阶段链路 ====================

    @Test
    void fullChain_jevL1_thenJevL4() {
        // L1 Jev → 电阻
        SystemOneResult l1Result = new SystemOneResult("jev", Map.of(
                "l1_row1", new SystemOneAnswer.Choice("11", 0.92)), 50);
        // L4 Jev → 片式固定电阻器
        SystemOneResult l4Result = new SystemOneResult("jev", Map.of(
                "l4_row1", new SystemOneAnswer.Choice("1101A1", 0.88)), 60);

        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenReturn(Mono.just(l1Result))
                .thenReturn(Mono.just(l4Result));

        JevCircuitBreaker l1Breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        LlmLevel1Classifier llmL1 = mock(LlmLevel1Classifier.class);
        JevLevel1Classifier jevL1 = new JevLevel1Classifier(client, llmL1, l1Breaker, bomProperties, categoryService);

        LlmMaterialClassifier llmL4 = mock(LlmMaterialClassifier.class);
        JevCircuitBreaker l4Breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        JevMaterialClassifier jevL4 = new JevMaterialClassifier(client, llmL4, l4Breaker, bomProperties);

        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("10kΩ 1% 0603").wrapper("0603").build();

        // L1
        List<Level1Result> l1Results = jevL1.classifyLevel1Batch(List.of(req));
        assertEquals(1, l1Results.size());
        assertEquals("11", l1Results.get(0).getLevel1Code());
        assertTrue(l1Results.get(0).isInScope());

        // L4 candidates from L1
        L4CandidateResolver resolver = new L4CandidateResolver(categoryService);
        Map<String, String> l4Candidates = resolver.resolveByLevel1("11");
        assertEquals(2, l4Candidates.size());

        // L4
        ClassificationRequest l4Req = ClassificationRequest.builder()
                .extRowId("row1").description("10kΩ 1% 0603").wrapper("0603")
                .l4Candidates(l4Candidates).build();
        List<ClassificationResult> l4Results = jevL4.classifyBatch(List.of(l4Req));

        assertEquals(1, l4Results.size());
        assertEquals("1101A1", l4Results.get(0).getLevel4Code());
        assertTrue(l4Results.get(0).isComponent());
        assertEquals("JEV", l4Results.get(0).getClassificationSource());
    }

    @Test
    void l1OutOfScope_skipL4() {
        SystemOneResult l1Result = new SystemOneResult("jev", Map.of(
                "l1_row1", new SystemOneAnswer.Choice("30", 0.9)), 50);
        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenReturn(Mono.just(l1Result));

        JevCircuitBreaker breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        LlmLevel1Classifier llmL1 = mock(LlmLevel1Classifier.class);
        JevLevel1Classifier jevL1 = new JevLevel1Classifier(client, llmL1, breaker, bomProperties, categoryService);

        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("客供料").build();

        List<Level1Result> results = jevL1.classifyLevel1Batch(List.of(req));
        assertFalse(results.get(0).isInScope());
    }

    // ==================== 降级路径 ====================

    @Test
    void jevL1Fail_fallbackToLlm_thenJevL4() {
        when(client.ask(anyString(), anyMap(), any(Duration.class)))
                .thenThrow(new RuntimeException("L1 timeout"))
                .thenReturn(Mono.just(new SystemOneResult("jev", Map.of(
                        "l4_row1", new SystemOneAnswer.Choice("1201B1", 0.85)), 60)));

        JevCircuitBreaker l1Breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        LlmLevel1Classifier llmL1 = mock(LlmLevel1Classifier.class);
        when(llmL1.classifyLevel1Batch(anyList())).thenReturn(List.of(
                Level1Result.builder().extRowId("row1").level1Code("12")
                        .level1Name("电容").confidence(0.8).inScope(true).source("LLM").build()));

        JevLevel1Classifier jevL1 = new JevLevel1Classifier(client, llmL1, l1Breaker, bomProperties, categoryService);

        ClassificationRequest req = ClassificationRequest.builder()
                .extRowId("row1").description("100nF").build();

        // L1 uses LLM fallback
        List<Level1Result> l1Results = jevL1.classifyLevel1Batch(List.of(req));
        assertEquals("LLM", l1Results.get(0).getSource());
        assertEquals("12", l1Results.get(0).getLevel1Code());

        // L4 still uses Jev (independent breaker)
        JevCircuitBreaker l4Breaker = new JevCircuitBreaker(3, 60_000, System::currentTimeMillis);
        LlmMaterialClassifier llmL4 = mock(LlmMaterialClassifier.class);
        JevMaterialClassifier jevL4 = new JevMaterialClassifier(client, llmL4, l4Breaker, bomProperties);

        ClassificationRequest l4Req = ClassificationRequest.builder()
                .extRowId("row1").description("100nF").l4Candidates(Map.of("1201B1", "MLCC")).build();
        List<ClassificationResult> l4Results = jevL4.classifyBatch(List.of(l4Req));

        assertEquals("JEV", l4Results.get(0).getClassificationSource());
        assertEquals("1201B1", l4Results.get(0).getLevel4Code());
    }

    // ==================== 熔断器独立性 ====================

    @Test
    void circuitBreakers_independent() {
        JevCircuitBreaker l1Breaker = new JevCircuitBreaker(2, 60_000, System::currentTimeMillis);
        JevCircuitBreaker l4Breaker = new JevCircuitBreaker(2, 60_000, System::currentTimeMillis);

        // Trip L1 breaker
        l1Breaker.onFailure();
        l1Breaker.onFailure();

        assertFalse(l1Breaker.allowRequest(), "L1 breaker should be open");
        assertTrue(l4Breaker.allowRequest(), "L4 breaker should still be closed");
    }

    // ==================== LlmNode 枚举 ====================

    @Test
    void llmNode_jevEntriesExist() {
        assertNotNull(LlmNode.JEV_L1_CLASSIFY);
        assertNotNull(LlmNode.JEV_L4_CLASSIFY);
        assertEquals("JEV_L1_CLASSIFY", LlmNode.JEV_L1_CLASSIFY.name());
        assertEquals("JEV_L4_CLASSIFY", LlmNode.JEV_L4_CLASSIFY.name());
    }

    // ==================== L1Result 属性 ====================

    @Test
    void level1Result_fullProperties() {
        Level1Result r = Level1Result.builder()
                .extRowId("x1").level1Code("12").level1Name("电容")
                .confidence(0.95).inScope(true).source("JEV").build();

        assertEquals("x1", r.getExtRowId());
        assertEquals("12", r.getLevel1Code());
        assertEquals("电容", r.getLevel1Name());
        assertEquals(0.95, r.getConfidence(), 0.01);
        assertTrue(r.isInScope());
        assertEquals("JEV", r.getSource());
    }

    // ==================== 候选解析器边界 ====================

    @Test
    void candidateResolver_truncation() {
        Map<String, String> bigMap = new LinkedHashMap<>();
        for (int i = 0; i < 60; i++) {
            bigMap.put("L4_" + String.format("%03d", i), "cat " + i);
        }
        when(categoryService.getLevel4ByLevel1("20")).thenReturn(bigMap);

        L4CandidateResolver resolver = new L4CandidateResolver(categoryService);
        Map<String, String> result = resolver.resolveByLevel1("20");

        assertEquals(50, result.size());
    }

    // ==================== 配置默认值 ====================

    @Test
    void bomProperties_jevDefaults() {
        BomProperties props = new BomProperties();
        BomProperties.JevClassification jev = props.getJev();

        assertTrue(jev.isEnabled());
        assertEquals(2000, jev.getTimeoutMs());
        assertEquals(3, jev.getCircuitBreakerFailureThreshold());
        assertEquals(30000, jev.getCircuitBreakerOpenDurationMs());
        assertEquals(0.5, jev.getMinConfidence());
        assertEquals(20, jev.getBatchSize());
        assertEquals(25, jev.getL1Scope().size());
        assertTrue(jev.getL1Scope().contains("11"));
        assertFalse(jev.getL1Scope().contains("30"));
        assertFalse(jev.getL1Scope().contains("34"));
        assertEquals(2, jev.getL1Exclude().size());
        assertTrue(jev.getL1Exclude().contains("30"));
        assertTrue(jev.getL1Exclude().contains("34"));
    }
}
