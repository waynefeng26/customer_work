package com.richard.fyoung.bom.enhance.classify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.enums.LlmNode;
import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import com.richard.fyoung.bom.enhance.param.ClassificationRequest;
import com.richard.fyoung.bom.llm.BomModelGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 基于 LLM 的 L1 分类器（降级方案）。
 * <p>使用 prompt 让 LLM 从 25 个 L1 大类中选择。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LlmLevel1Classifier implements Level1Classifier {

    private final BomModelGateway modelGateway;
    private final MaterialCategoryService categoryService;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    private static final int BATCH_SIZE = 20;

    @Override
    public List<Level1Result> classifyLevel1Batch(List<ClassificationRequest> requests) {
        if (requests == null || requests.isEmpty()) return List.of();

        List<Level1Result> allResults = new ArrayList<>();
        for (int i = 0; i < requests.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, requests.size());
            allResults.addAll(classifySingleBatch(requests.subList(i, end)));
        }
        return allResults;
    }

    private List<Level1Result> classifySingleBatch(List<ClassificationRequest> batch) {
        try {
            String prompt = buildPrompt(batch);
            String response = modelGateway.chat(
                    LlmNode.JEV_L1_CLASSIFY, null, null,
                    "你是电子元器件分类专家。请根据物料描述判断其所属的一级分类大类。", prompt, "v1");
            return parseResponse(response, batch);
        } catch (Exception e) {
            log.error("LLM L1 classification failed", e);
            return batch.stream()
                    .map(r -> Level1Result.builder()
                            .extRowId(r.getExtRowId())
                            .inScope(false)
                            .source("LLM")
                            .build())
                    .toList();
        }
    }

    String buildPrompt(List<ClassificationRequest> batch) {
        Map<String, String> l1Options = categoryService.getLevel1Options();

        StringBuilder sb = new StringBuilder();
        sb.append("## L1 大类选项\n");
        l1Options.forEach((code, name) -> sb.append("- ").append(code).append(": ").append(name).append("\n"));
        sb.append("- unknown: 无法判断\n\n");

        sb.append("## 物料行\n");
        for (ClassificationRequest req : batch) {
            sb.append(String.format("{\"key_id\": \"%s\", \"description\": \"%s\", \"wrapper\": \"%s\", \"name\": \"%s\"}\n",
                    req.getExtRowId(),
                    escape(req.getDescription()),
                    escape(req.getWrapper()),
                    escape(req.getCustMaterialName())));
        }

        sb.append("\n## 输出格式（JSON）\n");
        sb.append("{\"items\": [{\"key_id\": \"...\", \"level1_code\": \"11\", \"confidence\": 0.95}]}\n");
        sb.append("\n规则：只根据描述判断大类，无法判断时 level1_code 为 \"unknown\"。\n");

        return sb.toString();
    }

    List<Level1Result> parseResponse(String response, List<ClassificationRequest> batch) {
        try {
            String json = extractJson(response);
            JsonNode root = objectMapper.readTree(json);
            JsonNode items = root.has("items") ? root.get("items") : root;

            Map<String, ClassificationRequest> reqMap = new LinkedHashMap<>();
            batch.forEach(r -> reqMap.put(r.getExtRowId(), r));

            Map<String, String> l1Options = categoryService.getLevel1Options();
            List<Level1Result> results = new ArrayList<>();

            if (items.isArray()) {
                for (JsonNode item : items) {
                    String keyId = item.has("key_id") ? item.get("key_id").asText() : "";
                    String l1Code = item.has("level1_code") ? item.get("level1_code").asText() : "unknown";
                    double confidence = item.has("confidence") ? item.get("confidence").asDouble() : 0;

                    boolean isUnknown = "unknown".equals(l1Code) || !l1Options.containsKey(l1Code);

                    results.add(Level1Result.builder()
                            .extRowId(keyId)
                            .level1Code(isUnknown ? null : l1Code)
                            .level1Name(isUnknown ? null : l1Options.get(l1Code))
                            .confidence(confidence)
                            .inScope(!isUnknown && categoryService.isInScope(l1Code))
                            .source("LLM")
                            .build());
                }
            }

            for (ClassificationRequest req : batch) {
                if (results.stream().noneMatch(r -> req.getExtRowId().equals(r.getExtRowId()))) {
                    results.add(Level1Result.builder()
                            .extRowId(req.getExtRowId())
                            .inScope(false).source("LLM").build());
                }
            }
            return results;
        } catch (Exception e) {
            log.error("Failed to parse LLM L1 response", e);
            return batch.stream()
                    .map(r -> Level1Result.builder()
                            .extRowId(r.getExtRowId()).inScope(false).source("LLM").build())
                    .toList();
        }
    }

    static String extractJson(String text) {
        if (text == null) return "{}";
        text = text.strip();
        int start = text.indexOf("```json");
        if (start >= 0) {
            start = text.indexOf('\n', start) + 1;
            int end = text.indexOf("```", start);
            return end > start ? text.substring(start, end).strip() : text.substring(start).strip();
        }
        start = text.indexOf("```");
        if (start >= 0) {
            start = text.indexOf('\n', start) + 1;
            int end = text.indexOf("```", start);
            return end > start ? text.substring(start, end).strip() : text.substring(start).strip();
        }
        if (text.startsWith("{") || text.startsWith("[")) return text;
        return "{}";
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\"", "\\\"").replace("\n", " ");
    }
}
