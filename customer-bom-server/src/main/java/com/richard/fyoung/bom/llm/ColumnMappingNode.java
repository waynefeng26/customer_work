package com.richard.fyoung.bom.llm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import com.richard.fyoung.bom.convert.StandardTemplateFields;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.domain.enums.LlmNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 路径 C：LLM 列映射推断节点。
 * <p>
 * 给定客户 Excel 的解析结果（列头 + 预览数据），调用 LLM 推断列映射关系。
 * 输出经过服务端校验：只保留合法的标准字段名，不信任任何额外字段。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ColumnMappingNode {

    private final BomModelGateway modelGateway;
    private final ObjectMapper objectMapper;

    private static final String PROMPT_VERSION = "v1";
    private static final String PROMPT_PATH = "prompts/column_mapping/v1.md";

    /**
     * 执行 LLM 列映射推断。
     *
     * @param jobId      任务 ID（计量用）
     * @param tenantId   租户 ID
     * @param parseResult Excel 解析结果
     * @param bestHeader  最佳候选表头
     * @param refProfiles 参考模板列表
     * @return 映射结果（null 表示失败）
     */
    public ColumnMappingResult infer(Long jobId, String tenantId,
            ExcelParseResult parseResult, ExcelParseResult.HeaderCandidate bestHeader,
            List<BomColumnProfileDO> refProfiles) {

        String systemPrompt = loadAndFillPrompt(bestHeader, parseResult.getPreviewRows(), refProfiles);
        String userPrompt = buildUserPrompt(bestHeader);

        try {
            String llmResponse = modelGateway.chat(
                LlmNode.COLUMN_MAPPING, jobId, tenantId,
                systemPrompt, userPrompt, PROMPT_VERSION);

            return parseAndValidate(llmResponse, bestHeader);

        } catch (Exception e) {
            log.error("LLM column mapping failed for jobId={}", jobId, e);
            return null;
        }
    }

    private String loadAndFillPrompt(ExcelParseResult.HeaderCandidate bestHeader,
            List<Map<String, String>> previewRows, List<BomColumnProfileDO> refProfiles) {
        String template = loadPromptTemplate();

        // 1. 标准字段列表
        String targetFields = StandardTemplateFields.FIELD_TO_LABEL.entrySet().stream()
            .map(e -> "- `" + e.getValue() + "` (field: " + e.getKey() + ")")
            .collect(Collectors.joining("\n"));

        // 2. 参考模板
        String refText;
        if (refProfiles == null || refProfiles.isEmpty()) {
            refText = "无历史模板可参考";
        } else {
            StringBuilder sb = new StringBuilder();
            for (BomColumnProfileDO p : refProfiles) {
                sb.append("- Profile ").append(p.getId())
                    .append(" (").append(p.getCustomerCode()).append("): ")
                    .append(p.getMapping()).append("\n");
            }
            refText = sb.toString();
        }

        // 3. 表头候选
        String headerText = bestHeader.getColumns().stream()
            .map(c -> "\"" + c + "\"")
            .collect(Collectors.joining(", ", "[", "]"));

        // 4. 数据预览
        String previewText;
        if (previewRows == null || previewRows.isEmpty()) {
            previewText = "无预览数据";
        } else {
            try {
                previewText = objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(previewRows.subList(0, Math.min(5, previewRows.size())));
            } catch (Exception e) {
                previewText = previewRows.toString();
            }
        }

        return template
            .replace("{{target_fields}}", targetFields)
            .replace("{{reference_profiles}}", refText)
            .replace("{{header_candidates}}", headerText)
            .replace("{{preview}}", previewText);
    }

    private String buildUserPrompt(ExcelParseResult.HeaderCandidate bestHeader) {
        return "请分析以下 Excel 表头，输出 JSON 格式的列映射。\n\n"
            + "表头列（第 " + bestHeader.getHeaderRow() + " 行，Sheet " + bestHeader.getSheetIndex() + "）：\n"
            + bestHeader.getColumns().stream()
                .map(c -> "\"" + c + "\"")
                .collect(Collectors.joining(", ", "[", "]"))
            + "\n\n请严格按以下 JSON 格式输出（key 为标准中文标签，value 为客户Excel中的列名）：\n"
            + "```json\n{\"mapping\": {\"客户物料编码\": \"XXX\", ...}, \"confidence\": 0.85}\n```";
    }

    /**
     * 解析 LLM 响应并做服务端校验。
     * 只保留标准字段集合中存在的映射，不信任 LLM 额外发明的字段。
     */
    private ColumnMappingResult parseAndValidate(String llmResponse,
            ExcelParseResult.HeaderCandidate bestHeader) {
        String json = extractJson(llmResponse);
        if (json == null) {
            log.warn("LLM response does not contain valid JSON: {}", llmResponse);
            return null;
        }

        try {
            Map<String, Object> parsed = objectMapper.readValue(json, new TypeReference<>() {});

            @SuppressWarnings("unchecked")
            Map<String, String> rawMapping = (Map<String, String>) parsed.get("mapping");
            if (rawMapping == null || rawMapping.isEmpty()) {
                log.warn("LLM returned empty mapping");
                return null;
            }

            double confidence = 0.7;
            if (parsed.containsKey("confidence")) {
                confidence = ((Number) parsed.get("confidence")).doubleValue();
            }

            // 服务端校验：只保留标准标签集合中的 key
            Set<String> validLabels = new HashSet<>(StandardTemplateFields.ORDERED_LABELS);
            Map<String, String> validatedMapping = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : rawMapping.entrySet()) {
                if (validLabels.contains(entry.getKey())) {
                    validatedMapping.put(entry.getKey(), entry.getValue());
                } else {
                    log.debug("LLM returned unknown field, discarding: {}", entry.getKey());
                }
            }

            if (validatedMapping.isEmpty()) {
                log.warn("All LLM mappings were invalid");
                return null;
            }

            // 计算未映射列
            Set<String> mappedCustomerHeaders = new HashSet<>(validatedMapping.values());
            List<String> unmapped = bestHeader.getColumns().stream()
                .filter(c -> c != null && !c.isBlank() && !mappedCustomerHeaders.contains(c))
                .collect(Collectors.toList());

            ColumnMappingResult result = new ColumnMappingResult();
            result.setSource(ColumnMappingResult.MappingSource.AI);
            result.setMapping(validatedMapping);
            result.setConfidence(confidence);
            result.setHeaderRow(bestHeader.getHeaderRow());
            result.setSheetIndex(bestHeader.getSheetIndex());
            result.setUnmappedColumns(unmapped);

            log.info("LLM column mapping validated: {} valid, {} discarded, {} unmapped",
                validatedMapping.size(),
                rawMapping.size() - validatedMapping.size(),
                unmapped.size());

            return result;

        } catch (Exception e) {
            log.error("Failed to parse LLM mapping response", e);
            return null;
        }
    }

    /** 从 LLM 响应中提取 JSON 块（支持 ```json ``` 包裹或裸 JSON） */
    static String extractJson(String text) {
        if (text == null) return null;

        // 尝试提取 ```json ... ``` 包裹的 JSON
        int start = text.indexOf("```json");
        if (start >= 0) {
            start = text.indexOf('\n', start);
            if (start >= 0) {
                int end = text.indexOf("```", start + 1);
                if (end > start) {
                    return text.substring(start + 1, end).strip();
                }
            }
        }

        // 尝试提取 ``` ... ```
        start = text.indexOf("```");
        if (start >= 0) {
            start = text.indexOf('\n', start);
            if (start >= 0) {
                int end = text.indexOf("```", start + 1);
                if (end > start) {
                    return text.substring(start + 1, end).strip();
                }
            }
        }

        // 尝试找裸 JSON 对象
        int braceStart = text.indexOf('{');
        int braceEnd = text.lastIndexOf('}');
        if (braceStart >= 0 && braceEnd > braceStart) {
            return text.substring(braceStart, braceEnd + 1);
        }

        return null;
    }

    private String loadPromptTemplate() {
        try {
            ClassPathResource resource = new ClassPathResource(PROMPT_PATH);
            try (InputStream is = resource.getInputStream()) {
                return StreamUtils.copyToString(is, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            log.error("Failed to load prompt template: {}", PROMPT_PATH, e);
            throw new RuntimeException("Prompt template not found: " + PROMPT_PATH, e);
        }
    }
}
