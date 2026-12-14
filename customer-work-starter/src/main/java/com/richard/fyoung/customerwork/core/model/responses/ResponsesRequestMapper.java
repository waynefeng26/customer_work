package com.richard.fyoung.customerwork.core.model.responses;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.formatter.JsonSchema;
import io.agentscope.core.formatter.ResponseFormat;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.Source;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolChoice;
import io.agentscope.core.model.ToolSchema;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 AgentScope 的消息 / 工具 / 生成参数翻译成 OpenAI Responses API 的请求体。
 *
 * <h3>刻意的取舍</h3>
 * <ul>
 *   <li><b>无状态</b>：永远发 {@code store=false}、不用 {@code previous_response_id}，每轮把完整历史带上。
 *       与 Chat Completions 的语义一致，也避免请求依赖上游保存的会话。</li>
 *   <li><b>不发 temperature / top_p</b>：Responses 协议面向推理模型，网关上实测这两个参数会被
 *       400 拒绝（{@code Unsupported parameter: 'temperature'}）。而项目的默认生成参数总会带 temperature，
 *       若原样透传，这个协议下所有请求都会失败。确实需要的参数可经 {@code additionalBodyParams} 显式注入。</li>
 *   <li><b>不回放 reasoning 项</b>：实测多轮工具调用不回放上一轮的 reasoning 项也能正常续答，
 *       而框架的 {@code Msg} 本就不保存它。</li>
 * </ul>
 */
final class ResponsesRequestMapper {

    /** Responses 协议对 {@code max_output_tokens} 的下限，低于它上游返回 400。 */
    static final int MIN_MAX_OUTPUT_TOKENS = 16;

    private final ObjectMapper mapper;

    ResponsesRequestMapper(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    Map<String, Object> toRequestBody(String modelName, List<Msg> messages, List<ToolSchema> tools,
                                      GenerateOptions options, boolean stream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelName);
        body.put("input", toInput(messages));
        body.put("store", false);
        if (stream) {
            body.put("stream", true);
        }
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", toTools(tools));
            Object toolChoice = toToolChoice(options == null ? null : options.getToolChoice());
            if (toolChoice != null) {
                body.put("tool_choice", toolChoice);
            }
            if (options != null && options.getParallelToolCalls() != null) {
                body.put("parallel_tool_calls", options.getParallelToolCalls());
            }
        }
        if (options != null) {
            applyOptions(body, options);
            if (options.getAdditionalBodyParams() != null) {
                body.putAll(options.getAdditionalBodyParams());
            }
        }
        return body;
    }

    private void applyOptions(Map<String, Object> body, GenerateOptions options) {
        Integer maxOutput = options.getMaxCompletionTokens() != null
            ? options.getMaxCompletionTokens() : options.getMaxTokens();
        if (maxOutput != null && maxOutput > 0) {
            // 协议下限：max_output_tokens < 16 会被上游 400 拒绝。调用方（如认证的上下文窗口实测只要 8）
            // 是按 Chat Completions 的习惯给的小额度，这里抬到下限，别让它们在这个协议下无谓失败
            body.put("max_output_tokens", Math.max(maxOutput, MIN_MAX_OUTPUT_TOKENS));
        }
        if (StringUtils.hasText(options.getReasoningEffort())) {
            body.put("reasoning", Map.of("effort", options.getReasoningEffort().trim()));
        }
        Map<String, Object> format = toTextFormat(options.getResponseFormat());
        if (format != null) {
            body.put("text", Map.of("format", format));
        }
    }

    // ==================== 消息 ====================

    private List<Object> toInput(List<Msg> messages) {
        List<Object> input = new ArrayList<>();
        if (messages == null) {
            return input;
        }
        for (Msg msg : messages) {
            convertMessage(msg, input);
        }
        return input;
    }

    private void convertMessage(Msg msg, List<Object> out) {
        MsgRole role = msg.getRole();
        String roleName = role == MsgRole.ASSISTANT ? "assistant" : role == MsgRole.SYSTEM ? "system" : "user";
        List<Map<String, Object>> parts = new ArrayList<>();
        List<ContentBlock> blocks = msg.getContent();
        if (blocks != null) {
            for (ContentBlock block : blocks) {
                if (block instanceof TextBlock text) {
                    if (StringUtils.hasText(text.getText())) {
                        parts.add(textPart(roleName, text.getText()));
                    }
                } else if (block instanceof ImageBlock image) {
                    Map<String, Object> part = imagePart(image);
                    if (part != null && "user".equals(roleName)) {
                        parts.add(part);
                    }
                } else if (block instanceof ToolUseBlock use) {
                    flush(roleName, parts, out);
                    out.add(functionCall(use));
                } else if (block instanceof ToolResultBlock result) {
                    flush(roleName, parts, out);
                    out.add(functionCallOutput(result));
                }
                // ThinkingBlock 等其他块不回放：reasoning 项由上游自己维护，回传反而可能触发校验错误
            }
        }
        flush(roleName, parts, out);
    }

    /** 把攒下的文本 / 图片片段落成一条消息项。system 用纯字符串（实测可用且最通用）。 */
    private void flush(String roleName, List<Map<String, Object>> parts, List<Object> out) {
        if (parts.isEmpty()) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("role", roleName);
        if ("system".equals(roleName)) {
            StringBuilder text = new StringBuilder();
            for (Map<String, Object> part : parts) {
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append(part.get("text"));
            }
            item.put("content", text.toString());
        } else {
            item.put("content", new ArrayList<>(parts));
        }
        out.add(item);
        parts.clear();
    }

    private Map<String, Object> textPart(String roleName, String text) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "assistant".equals(roleName) ? "output_text" : "input_text");
        part.put("text", text);
        return part;
    }

    private Map<String, Object> imagePart(ImageBlock image) {
        Source source = image.getSource();
        String url = null;
        if (source instanceof URLSource urlSource) {
            url = urlSource.getUrl();
        } else if (source instanceof Base64Source base64) {
            url = "data:" + base64.getMediaType() + ";base64," + base64.getData();
        }
        if (!StringUtils.hasText(url)) {
            return null;
        }
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "input_image");
        part.put("image_url", url);
        return part;
    }

    private Map<String, Object> functionCall(ToolUseBlock use) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "function_call");
        item.put("call_id", use.getId());
        item.put("name", use.getName());
        item.put("arguments", arguments(use));
        return item;
    }

    /** 优先用解析后的入参重新序列化；入参为空时退回原始参数串，再不行给空对象（该字段上游必填）。 */
    private String arguments(ToolUseBlock use) {
        try {
            Map<String, Object> input = use.getInput();
            if (input != null && !input.isEmpty()) {
                return mapper.writeValueAsString(input);
            }
        } catch (JsonProcessingException e) {
            // 落到下面用原始串
        }
        String raw = use.getContent();
        return StringUtils.hasText(raw) ? raw : "{}";
    }

    private Map<String, Object> functionCallOutput(ToolResultBlock result) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "function_call_output");
        item.put("call_id", result.getId());
        item.put("output", outputText(result));
        return item;
    }

    private String outputText(ToolResultBlock result) {
        StringBuilder text = new StringBuilder();
        if (result.getOutput() != null) {
            for (ContentBlock block : result.getOutput()) {
                if (block instanceof TextBlock textBlock && textBlock.getText() != null) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(textBlock.getText());
                }
            }
        }
        return text.toString();
    }

    // ==================== 工具 ====================

    private List<Object> toTools(List<ToolSchema> tools) {
        List<Object> result = new ArrayList<>();
        for (ToolSchema tool : tools) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", "function");
            item.put("name", tool.getName());
            if (StringUtils.hasText(tool.getDescription())) {
                item.put("description", tool.getDescription());
            }
            item.put("parameters", tool.getParameters() == null
                ? Map.of("type", "object", "properties", Map.of()) : tool.getParameters());
            if (tool.getStrict() != null) {
                item.put("strict", tool.getStrict());
            }
            result.add(item);
        }
        return result;
    }

    private Object toToolChoice(ToolChoice choice) {
        if (choice == null) {
            return null;
        }
        if (choice instanceof ToolChoice.Auto) {
            return "auto";
        }
        if (choice instanceof ToolChoice.Required) {
            return "required";
        }
        if (choice instanceof ToolChoice.None) {
            return "none";
        }
        if (choice instanceof ToolChoice.Specific specific) {
            return Map.of("type", "function", "name", specific.toolName());
        }
        return null;
    }

    // ==================== 结构化输出 ====================

    private Map<String, Object> toTextFormat(ResponseFormat format) {
        if (format == null || format.getType() == null) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        switch (format.getType()) {
            case "json_schema": {
                JsonSchema schema = format.getJsonSchema();
                if (schema == null) {
                    return null;
                }
                result.put("type", "json_schema");
                result.put("name", StringUtils.hasText(schema.getName()) ? schema.getName() : "response");
                if (StringUtils.hasText(schema.getDescription())) {
                    result.put("description", schema.getDescription());
                }
                result.put("schema", schema.getSchema());
                if (schema.getStrict() != null) {
                    result.put("strict", schema.getStrict());
                }
                return result;
            }
            case "json_object":
                result.put("type", "json_object");
                return result;
            case "text":
                result.put("type", "text");
                return result;
            default:
                return null;
        }
    }
}
