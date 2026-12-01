package com.richard.fyoung.bom.enhance.param;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.customerwork.capability.typesafe.JevCircuitBreaker;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneAnswer;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneClient;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneQuestion;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneResult;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.*;

/**
 * 基于 Jev（TypeSafe System One）的 L4 物料分类器。
 * <p>使用 Choice 问题在 L1 下的 L4 候选中选择，熔断时降级到 LlmMaterialClassifier。
 * Jev 只做分类，不做参数抽取；normAttrs 留空由 ParameterExtractor 后续处理。</p>
 */
@Slf4j
public class JevMaterialClassifier implements MaterialClassifier {

    private final SystemOneClient systemOneClient;
    private final LlmMaterialClassifier llmFallback;
    private final JevCircuitBreaker circuitBreaker;
    private final BomProperties bomProperties;

    public JevMaterialClassifier(SystemOneClient systemOneClient,
                                  LlmMaterialClassifier llmFallback,
                                  JevCircuitBreaker circuitBreaker,
                                  BomProperties bomProperties) {
        this.systemOneClient = systemOneClient;
        this.llmFallback = llmFallback;
        this.circuitBreaker = circuitBreaker;
        this.bomProperties = bomProperties;
    }

    @Override
    public List<ClassificationResult> classifyBatch(List<ClassificationRequest> requests) {
        if (requests == null || requests.isEmpty()) return List.of();

        if (!bomProperties.getJev().isEnabled()) {
            return llmFallback.classifyBatch(requests);
        }

        if (!circuitBreaker.allowRequest()) {
            log.warn("Jev L4 circuit breaker open, falling back to LLM");
            return llmFallback.classifyBatch(requests);
        }

        try {
            List<ClassificationResult> results = classifyWithJev(requests);
            circuitBreaker.onSuccess();
            return results;
        } catch (Exception e) {
            boolean tripped = circuitBreaker.onFailure();
            if (tripped) {
                log.error("Jev L4 classification failed and circuit breaker tripped", e);
            } else {
                log.warn("Jev L4 classification failed, falling back to LLM", e);
            }
            return llmFallback.classifyBatch(requests);
        }
    }

    private List<ClassificationResult> classifyWithJev(List<ClassificationRequest> requests) {
        int batchSize = bomProperties.getJev().getBatchSize();
        List<ClassificationResult> allResults = new ArrayList<>();

        for (int i = 0; i < requests.size(); i += batchSize) {
            int end = Math.min(i + batchSize, requests.size());
            allResults.addAll(classifySingleBatch(requests.subList(i, end)));
        }
        return allResults;
    }

    private List<ClassificationResult> classifySingleBatch(List<ClassificationRequest> batch) {
        Map<String, ClassificationRequest> requestMap = new LinkedHashMap<>();
        Map<String, SystemOneQuestion> questions = new LinkedHashMap<>();

        for (ClassificationRequest req : batch) {
            String qId = "l4_" + req.getExtRowId();
            requestMap.put(qId, req);

            Map<String, String> criteria = new LinkedHashMap<>();
            if (req.getL4Candidates() != null) {
                criteria.putAll(req.getL4Candidates());
            }
            criteria.put("none", "无法判断或非电子元器件");

            questions.put(qId, new SystemOneQuestion.Choice(
                    "判断该物料属于以下哪个四级细分类。如无法判断，选 none。",
                    criteria));
        }

        String state = buildBatchState(batch);
        Duration timeout = Duration.ofMillis(bomProperties.getJev().getTimeoutMs());
        SystemOneResult result = systemOneClient.ask(state, questions, timeout)
                .block(timeout.plusSeconds(1));

        if (result == null) {
            throw new RuntimeException("Jev L4 returned null result");
        }

        double minConf = bomProperties.getJev().getMinConfidence();
        List<ClassificationResult> results = new ArrayList<>();

        for (ClassificationRequest req : batch) {
            String qId = "l4_" + req.getExtRowId();
            Optional<SystemOneAnswer.Choice> answer = result.choice(qId);

            if (answer.isPresent()) {
                SystemOneAnswer.Choice choice = answer.get();
                String l4Code = choice.choice();
                boolean isNone = "none".equals(l4Code);
                boolean lowConf = choice.confidence() < minConf;

                // Validate L4 is in candidates
                if (!isNone && req.getL4Candidates() != null
                        && !req.getL4Candidates().containsKey(l4Code)) {
                    log.warn("Jev returned L4 '{}' not in candidates, treating as none", l4Code);
                    l4Code = "none";
                    isNone = true;
                }

                results.add(ClassificationResult.builder()
                        .extRowId(req.getExtRowId())
                        .level4Code(isNone || lowConf ? "none" : l4Code)
                        .l4Confidence(choice.confidence())
                        .isComponent(!isNone && !lowConf)
                        .classificationSource("JEV")
                        .normAttrs(Map.of())
                        .missingHard(List.of())
                        .build());
            } else {
                results.add(ClassificationResult.builder()
                        .extRowId(req.getExtRowId())
                        .level4Code("none")
                        .l4Confidence(0)
                        .isComponent(false)
                        .classificationSource("JEV")
                        .normAttrs(Map.of())
                        .missingHard(List.of())
                        .build());
            }
        }
        return results;
    }

    private String buildBatchState(List<ClassificationRequest> batch) {
        if (batch.size() == 1) {
            ClassificationRequest r = batch.get(0);
            return String.format("描述: %s | 封装: %s | 物料名: %s",
                    safe(r.getDescription()), safe(r.getWrapper()), safe(r.getCustMaterialName()));
        }
        StringBuilder sb = new StringBuilder();
        for (ClassificationRequest r : batch) {
            sb.append(String.format("[%s] 描述: %s | 封装: %s | 物料名: %s\n",
                    r.getExtRowId(), safe(r.getDescription()),
                    safe(r.getWrapper()), safe(r.getCustMaterialName())));
        }
        return sb.toString();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
