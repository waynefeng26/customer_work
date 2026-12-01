package com.richard.fyoung.bom.enhance.classify;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import com.richard.fyoung.bom.enhance.param.ClassificationRequest;
import com.richard.fyoung.customerwork.capability.typesafe.JevCircuitBreaker;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneAnswer;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneClient;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneQuestion;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneResult;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.*;

/**
 * 基于 Jev（TypeSafe System One）的 L1 分类器。
 * <p>使用 Choice 问题在 25 个 L1 大类中选择，熔断时降级到 LLM。</p>
 */
@Slf4j
public class JevLevel1Classifier implements Level1Classifier {

    private final SystemOneClient systemOneClient;
    private final Level1Classifier llmFallback;
    private final JevCircuitBreaker circuitBreaker;
    private final BomProperties bomProperties;
    private final MaterialCategoryService categoryService;

    public JevLevel1Classifier(SystemOneClient systemOneClient,
                                Level1Classifier llmFallback,
                                JevCircuitBreaker circuitBreaker,
                                BomProperties bomProperties,
                                MaterialCategoryService categoryService) {
        this.systemOneClient = systemOneClient;
        this.llmFallback = llmFallback;
        this.circuitBreaker = circuitBreaker;
        this.bomProperties = bomProperties;
        this.categoryService = categoryService;
    }

    @Override
    public List<Level1Result> classifyLevel1Batch(List<ClassificationRequest> requests) {
        if (requests == null || requests.isEmpty()) return List.of();

        if (!bomProperties.getJev().isEnabled() || !circuitBreaker.allowRequest()) {
            log.debug("Jev L1 disabled or circuit open, falling back to LLM");
            return llmFallback.classifyLevel1Batch(requests);
        }

        try {
            List<Level1Result> results = classifyWithJev(requests);
            circuitBreaker.onSuccess();
            return results;
        } catch (Exception e) {
            boolean tripped = circuitBreaker.onFailure();
            if (tripped) {
                log.error("Jev L1 classification failed and circuit breaker tripped", e);
            } else {
                log.warn("Jev L1 classification failed, falling back to LLM", e);
            }
            return llmFallback.classifyLevel1Batch(requests);
        }
    }

    private List<Level1Result> classifyWithJev(List<ClassificationRequest> requests) {
        int batchSize = bomProperties.getJev().getBatchSize();
        List<Level1Result> allResults = new ArrayList<>();

        for (int i = 0; i < requests.size(); i += batchSize) {
            int end = Math.min(i + batchSize, requests.size());
            List<ClassificationRequest> batch = requests.subList(i, end);
            allResults.addAll(classifySingleBatch(batch));
        }
        return allResults;
    }

    private List<Level1Result> classifySingleBatch(List<ClassificationRequest> batch) {
        Map<String, String> l1Options = categoryService.getLevel1Options();
        if (l1Options.isEmpty()) {
            log.warn("Category tree empty, falling back to LLM for L1 classification");
            return llmFallback.classifyLevel1Batch(batch);
        }

        Map<String, ClassificationRequest> requestMap = new LinkedHashMap<>();
        Map<String, SystemOneQuestion> questions = new LinkedHashMap<>();

        for (ClassificationRequest req : batch) {
            String qId = "l1_" + req.getExtRowId();
            requestMap.put(qId, req);

            Map<String, String> criteria = new LinkedHashMap<>(l1Options);
            criteria.put("unknown", "无法判断或不属于以上任何分类");

            questions.put(qId, new SystemOneQuestion.Choice(
                    "判断该物料属于以下哪个一级分类大类。如无法判断，选 unknown。",
                    criteria));
        }

        String state = buildBatchState(batch);
        Duration timeout = Duration.ofMillis(bomProperties.getJev().getTimeoutMs());
        SystemOneResult result = systemOneClient.ask(state, questions, timeout)
                .block(timeout.plusSeconds(1));

        if (result == null) {
            throw new RuntimeException("Jev L1 returned null result");
        }

        double minConf = bomProperties.getJev().getMinConfidence();
        List<Level1Result> results = new ArrayList<>();

        for (ClassificationRequest req : batch) {
            String qId = "l1_" + req.getExtRowId();
            Optional<SystemOneAnswer.Choice> answer = result.choice(qId);

            if (answer.isPresent()) {
                SystemOneAnswer.Choice choice = answer.get();
                String l1Code = choice.choice();
                boolean isUnknown = "unknown".equals(l1Code);
                boolean lowConf = choice.confidence() < minConf;

                if (isUnknown || lowConf) {
                    results.add(Level1Result.builder()
                            .extRowId(req.getExtRowId())
                            .confidence(choice.confidence())
                            .inScope(false)
                            .source("JEV")
                            .build());
                } else {
                    results.add(Level1Result.builder()
                            .extRowId(req.getExtRowId())
                            .level1Code(l1Code)
                            .level1Name(l1Options.get(l1Code))
                            .confidence(choice.confidence())
                            .inScope(categoryService.isInScope(l1Code))
                            .source("JEV")
                            .build());
                }
            } else {
                results.add(Level1Result.builder()
                        .extRowId(req.getExtRowId())
                        .inScope(false)
                        .source("JEV")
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
