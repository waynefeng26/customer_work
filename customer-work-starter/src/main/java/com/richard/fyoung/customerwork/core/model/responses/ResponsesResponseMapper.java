package com.richard.fyoung.customerwork.core.model.responses;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 把 Responses API 的返回（整包 JSON 或 SSE 事件流）翻译成 AgentScope 的 {@link ChatResponse}。
 *
 * <p>流式只在「文本 / 推理摘要」上做增量；工具调用等到 {@code response.output_item.done}
 * 再整条发出——这样下游拿到的永远是参数完整、可解析的 {@link ToolUseBlock}，
 * 不依赖框架对「半截 JSON 参数」的拼接行为。</p>
 */
final class ResponsesResponseMapper {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper mapper;

    ResponsesResponseMapper(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    // ==================== 非流式 ====================

    ChatResponse toChatResponse(JsonNode root) {
        String status = root.path("status").asText("");
        if ("failed".equals(status) || (root.hasNonNull("error") && root.path("output").isMissingNode())) {
            throw new ResponsesApiException(0, errorMessage(root.path("error")));
        }
        List<ContentBlock> content = new ArrayList<>();
        boolean toolCalled = false;
        for (JsonNode item : root.path("output")) {
            String type = item.path("type").asText("");
            switch (type) {
                case "message":
                    for (JsonNode part : item.path("content")) {
                        String partType = part.path("type").asText("");
                        String text = "refusal".equals(partType)
                            ? part.path("refusal").asText("") : part.path("text").asText("");
                        if (StringUtils.hasText(text) && ("output_text".equals(partType) || "refusal".equals(partType))) {
                            content.add(TextBlock.builder().text(text).build());
                        }
                    }
                    break;
                case "reasoning": {
                    String thinking = reasoningText(item);
                    if (StringUtils.hasText(thinking)) {
                        content.add(ThinkingBlock.builder().thinking(thinking).build());
                    }
                    break;
                }
                case "function_call":
                    content.add(toolUse(item));
                    toolCalled = true;
                    break;
                default:
                    break;
            }
        }
        return ChatResponse.builder()
            .id(root.path("id").asText(null))
            .content(content)
            .usage(usage(root.path("usage")))
            .finishReason(finishReason(root, toolCalled))
            .build();
    }

    private String reasoningText(JsonNode item) {
        StringBuilder text = new StringBuilder();
        for (JsonNode summary : item.path("summary")) {
            appendLine(text, summary.path("text").asText(""));
        }
        for (JsonNode part : item.path("content")) {
            appendLine(text, part.path("text").asText(""));
        }
        return text.toString();
    }

    private void appendLine(StringBuilder text, String line) {
        if (!StringUtils.hasText(line)) {
            return;
        }
        if (text.length() > 0) {
            text.append('\n');
        }
        text.append(line);
    }

    private ToolUseBlock toolUse(JsonNode item) {
        String raw = item.path("arguments").asText("");
        Map<String, Object> input = Map.of();
        Map<String, Object> metadata = null;
        if (StringUtils.hasText(raw)) {
            try {
                input = mapper.readValue(raw, MAP_TYPE);
            } catch (Exception e) {
                metadata = Map.of(ToolUseBlock.METADATA_MALFORMED_ARGUMENTS, Boolean.TRUE);
            }
        }
        ToolUseBlock.Builder builder = ToolUseBlock.builder()
            .id(item.path("call_id").asText(item.path("id").asText("")))
            .name(item.path("name").asText(""))
            .input(input)
            .content(raw);
        if (metadata != null) {
            builder.metadata(metadata);
        }
        return builder.build();
    }

    private ChatUsage usage(JsonNode usage) {
        if (usage == null || usage.isMissingNode() || usage.isNull()) {
            return null;
        }
        return ChatUsage.builder()
            .inputTokens(usage.path("input_tokens").asInt(0))
            .outputTokens(usage.path("output_tokens").asInt(0))
            .cachedTokens(usage.path("input_tokens_details").path("cached_tokens").asInt(0))
            .reasoningTokens(usage.path("output_tokens_details").path("reasoning_tokens").asInt(0))
            .time(0)
            .build();
    }

    private String finishReason(JsonNode root, boolean toolCalled) {
        if (toolCalled) {
            return "tool_calls";
        }
        if ("incomplete".equals(root.path("status").asText(""))) {
            String reason = root.path("incomplete_details").path("reason").asText("");
            return "content_filter".equals(reason) ? "content_filter" : "length";
        }
        return "stop";
    }

    private String errorMessage(JsonNode error) {
        if (error == null || error.isMissingNode() || error.isNull()) {
            return "responses request failed";
        }
        String message = error.path("message").asText("");
        return StringUtils.hasText(message) ? message : error.toString();
    }

    // ==================== 流式 ====================

    StreamState newStream() {
        return new StreamState();
    }

    /** 一次流式调用的状态机；一个实例只服务一个请求，非线程安全。 */
    final class StreamState {

        private String responseId;
        private boolean emittedContent;
        private boolean toolCalled;

        /** 处理一个 SSE 事件，返回应当向下游发出的分片（可能为空）。 */
        List<ChatResponse> onEvent(JsonNode data) {
            String type = data.path("type").asText("");
            switch (type) {
                case "response.created":
                    responseId = data.path("response").path("id").asText(null);
                    return List.of();
                case "response.output_text.delta":
                case "response.refusal.delta":
                    return text(data.path("delta").asText(""));
                case "response.reasoning_summary_text.delta":
                case "response.reasoning_text.delta":
                    return thinking(data.path("delta").asText(""));
                case "response.output_item.done": {
                    JsonNode item = data.path("item");
                    if ("function_call".equals(item.path("type").asText(""))) {
                        emittedContent = true;
                        toolCalled = true;
                        return List.of(chunk(List.of(toolUse(item)), null, null));
                    }
                    return List.of();
                }
                case "response.completed":
                case "response.incomplete":
                    return List.of(finish(data.path("response")));
                case "response.failed":
                    throw new ResponsesApiException(0, errorMessage(data.path("response").path("error")));
                case "error":
                    throw new ResponsesApiException(0, StringUtils.hasText(data.path("message").asText(""))
                        ? data.path("message").asText() : errorMessage(data.path("error")));
                default:
                    return List.of();
            }
        }

        private List<ChatResponse> text(String delta) {
            if (!StringUtils.hasText(delta)) {
                return List.of();
            }
            emittedContent = true;
            return List.of(chunk(List.of(TextBlock.builder().text(delta).build()), null, null));
        }

        private List<ChatResponse> thinking(String delta) {
            if (!StringUtils.hasText(delta)) {
                return List.of();
            }
            return List.of(chunk(List.of(ThinkingBlock.builder().thinking(delta).build()), null, null));
        }

        /**
         * 收尾分片：带 usage 和结束原因。若整条流里一个内容事件都没出现（个别网关只在 completed 里给整包），
         * 退回用整包内容，免得调用方什么都收不到。
         */
        private ChatResponse finish(JsonNode response) {
            if (!emittedContent) {
                ChatResponse whole = toChatResponse(response);
                if (whole.getContent() != null && !whole.getContent().isEmpty()) {
                    return whole;
                }
            }
            return chunk(List.of(), usage(response.path("usage")), finishReason(response, toolCalled));
        }

        private ChatResponse chunk(List<ContentBlock> content, ChatUsage usage, String finishReason) {
            return ChatResponse.builder().id(responseId).content(content).usage(usage)
                .finishReason(finishReason).build();
        }
    }
}
