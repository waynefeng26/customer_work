package com.richard.fyoung.bom.enhance.param;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.enums.LlmNode;
import com.richard.fyoung.bom.llm.BomModelGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 基于 LLM 的物料分类 + 参数抽取实现（降级路径）。
 * <p>P5+ 可引入 Jev 加速分类后，本实现作为 Jev 熔断时的降级。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LlmMaterialClassifier implements MaterialClassifier {

    private final BomModelGateway modelGateway;
    private final ObjectMapper objectMapper;

    private static final int BATCH_SIZE = 20;

    @Override
    public List<ClassificationResult> classifyBatch(List<ClassificationRequest> requests) {
        if (requests == null || requests.isEmpty()) return List.of();

        List<ClassificationResult> allResults = new ArrayList<>();

        for (int i = 0; i < requests.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, requests.size());
            List<ClassificationRequest> batch = requests.subList(i, end);
            List<ClassificationResult> batchResults = classifySingleBatch(batch);
            allResults.addAll(batchResults);
        }

        return allResults;
    }

    private List<ClassificationResult> classifySingleBatch(List<ClassificationRequest> batch) {
        try {
            String prompt = buildPrompt(batch);
            String response = modelGateway.chat(
                    LlmNode.L4_PARAM, null, null,
                    "你是电子元器件分类与参数抽取专家。", prompt, "v1");
            return parseResponse(response, batch);
        } catch (Exception e) {
            log.error("LLM classification batch failed, returning empty results", e);
            return batch.stream()
                    .map(r -> ClassificationResult.builder()
                            .extRowId(r.getExtRowId())
                            .level4Code("none")
                            .l4Confidence(0)
                            .isComponent(false)
                            .classificationSource("LLM")
                            .normAttrs(Map.of())
                            .missingHard(List.of())
                            .build())
                    .toList();
        }
    }

    String buildPrompt(List<ClassificationRequest> batch) {
        String template = loadTemplate();

        StringBuilder candidatesSection = new StringBuilder();
        Set<String> allCodes = new LinkedHashSet<>();
        for (ClassificationRequest req : batch) {
            if (req.getL4Candidates() != null) allCodes.addAll(req.getL4Candidates().keySet());
        }

        if (!batch.isEmpty() && batch.get(0).getL4Candidates() != null) {
            batch.get(0).getL4Candidates().forEach((code, name) ->
                    candidatesSection.append("- ").append(code).append(": ").append(name).append("\n"));
        }

        StringBuilder itemsSection = new StringBuilder();
        for (int i = 0; i < batch.size(); i++) {
            ClassificationRequest req = batch.get(i);
            itemsSection.append(String.format(
                    "{\"key_id\": \"%s\", \"description\": \"%s\", \"wrapper\": \"%s\", \"name\": \"%s\"}\n",
                    req.getExtRowId(),
                    escape(req.getDescription()),
                    escape(req.getWrapper()),
                    escape(req.getCustMaterialName())));
        }

        return template
                .replace("{{l4_candidates}}", candidatesSection.toString())
                .replace("{{items}}", itemsSection.toString());
    }

    List<ClassificationResult> parseResponse(String response, List<ClassificationRequest> batch) {
        try {
            String json = extractJson(response);
            JsonNode root = objectMapper.readTree(json);
            JsonNode items = root.has("items") ? root.get("items") : root;

            Map<String, ClassificationRequest> requestMap = new LinkedHashMap<>();
            batch.forEach(r -> requestMap.put(r.getExtRowId(), r));

            List<ClassificationResult> results = new ArrayList<>();

            if (items.isArray()) {
                for (JsonNode item : items) {
                    String keyId = item.has("key_id") ? item.get("key_id").asText() : "";
                    ClassificationRequest req = requestMap.get(keyId);

                    String l4Code = item.has("level4_code") ? item.get("level4_code").asText() : "none";
                    double confidence = item.has("l4_confidence") ? item.get("l4_confidence").asDouble() : 0;
                    boolean notComponent = item.has("not_a_component") && item.get("not_a_component").asBoolean();

                    // 验证 L4 code 在候选中
                    if (req != null && req.getL4Candidates() != null
                            && !req.getL4Candidates().containsKey(l4Code) && !"none".equals(l4Code)) {
                        log.warn("LLM returned L4 code '{}' not in candidates, treating as none", l4Code);
                        l4Code = "none";
                        confidence = 0;
                    }

                    Map<String, NormAttr> attrs = parseAttributes(item);

                    results.add(ClassificationResult.builder()
                            .extRowId(keyId)
                            .level4Code(notComponent ? "none" : l4Code)
                            .l4Confidence(confidence)
                            .isComponent(!notComponent)
                            .classificationSource("LLM")
                            .normAttrs(attrs)
                            .missingHard(List.of())
                            .build());
                }
            }

            // 补齐未返回的行
            for (ClassificationRequest req : batch) {
                if (results.stream().noneMatch(r -> req.getExtRowId().equals(r.getExtRowId()))) {
                    results.add(ClassificationResult.builder()
                            .extRowId(req.getExtRowId())
                            .level4Code("none").l4Confidence(0).isComponent(false)
                            .classificationSource("LLM").normAttrs(Map.of()).missingHard(List.of())
                            .build());
                }
            }

            return results;
        } catch (Exception e) {
            log.error("Failed to parse LLM classification response", e);
            return batch.stream()
                    .map(r -> ClassificationResult.builder()
                            .extRowId(r.getExtRowId()).level4Code("none").l4Confidence(0)
                            .isComponent(false).classificationSource("LLM")
                            .normAttrs(Map.of()).missingHard(List.of()).build())
                    .toList();
        }
    }

    private Map<String, NormAttr> parseAttributes(JsonNode item) {
        Map<String, NormAttr> attrs = new LinkedHashMap<>();
        JsonNode attrNode = item.get("attributes");
        if (attrNode == null || !attrNode.isObject()) return attrs;

        attrNode.fields().forEachRemaining(entry -> {
            String attrCode = entry.getKey();
            JsonNode v = entry.getValue();
            String value = v.has("value") ? v.get("value").asText() : null;
            String unit = v.has("unit") ? v.get("unit").asText() : null;
            String sourceText = v.has("source_text") ? v.get("source_text").asText() : null;

            if (value != null) {
                attrs.put(attrCode, NormAttr.builder()
                        .attrCode(attrCode)
                        .sourceText(sourceText != null ? sourceText : value)
                        .normText(value)
                        .extractionMethod("LLM")
                        .build());
            }
        });
        return attrs;
    }

    static String extractJson(String text) {
        if (text == null) return "{}";
        text = text.strip();
        // Handle ```json blocks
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

    private String loadTemplate() {
        try {
            return StreamUtils.copyToString(
                    new ClassPathResource("prompts/l4_classify/v1.md").getInputStream(),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("Failed to load l4_classify prompt template, using inline", e);
            return FALLBACK_PROMPT;
        }
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\"", "\\\"").replace("\n", " ");
    }

    private static final String FALLBACK_PROMPT = """
            你是一个电子元器件分类专家。请根据物料描述判断其四级分类，并提取结构化参数。

            ## L4 候选
            {{l4_candidates}}

            ## 物料行
            {{items}}

            ## 输出格式（JSON）
            {"items": [{"key_id": "...", "level4_code": "...", "l4_confidence": 0.95,
              "not_a_component": false, "attributes": {"capacity": {"value":"100","unit":"nF","source_text":"100nF"}}}]}

            规则：只抽取描述中明确出现的信息，不推测。无法判断 L4 时 level4_code 为 "none"。
            """;
}
