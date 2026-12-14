package com.richard.fyoung.customerwork.core.model.responses;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.formatter.JsonSchema;
import io.agentscope.core.formatter.ResponseFormat;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolChoice;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AgentScope 消息 / 工具 / 参数 → Responses 请求体的翻译契约。 */
class ResponsesRequestMapperTest {

    private final ResponsesRequestMapper mapper = new ResponsesRequestMapper(new ObjectMapper());

    private static Msg msg(MsgRole role, io.agentscope.core.message.ContentBlock... blocks) {
        return Msg.builder().role(role).content(List.of(blocks)).build();
    }

    private static TextBlock text(String value) {
        return TextBlock.builder().text(value).build();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> input(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("input");
    }

    @Test
    @DisplayName("多轮工具调用历史：system / user / assistant 文本 / function_call / function_call_output 依次翻译")
    @SuppressWarnings("unchecked")
    void translatesToolConversation() {
        ToolUseBlock use = ToolUseBlock.builder().id("call_1").name("get_weather")
            .input(Map.of("city", "北京")).content("{\"city\":\"北京\"}").build();
        List<Msg> messages = List.of(
            msg(MsgRole.SYSTEM, text("你是客服")),
            msg(MsgRole.USER, text("北京天气？")),
            msg(MsgRole.ASSISTANT, text("我来查"), use, ThinkingBlock.builder().thinking("内部推理").build()),
            msg(MsgRole.TOOL, ToolResultBlock.of("call_1", "get_weather", text("晴 25 度"))));

        Map<String, Object> body = mapper.toRequestBody("gpt-6-luna", messages, List.of(), null, false);
        List<Map<String, Object>> items = input(body);

        assertEquals("gpt-6-luna", body.get("model"));
        assertEquals(Boolean.FALSE, body.get("store"), "无状态：不依赖上游保存会话");
        assertEquals(5, items.size());
        assertEquals("system", items.get(0).get("role"));
        assertEquals("你是客服", items.get(0).get("content"));
        assertEquals("user", items.get(1).get("role"));
        assertEquals("input_text", ((List<Map<String, Object>>) items.get(1).get("content")).get(0).get("type"));
        assertEquals("assistant", items.get(2).get("role"));
        assertEquals("output_text", ((List<Map<String, Object>>) items.get(2).get("content")).get(0).get("type"));
        assertEquals("function_call", items.get(3).get("type"));
        assertEquals("call_1", items.get(3).get("call_id"));
        assertEquals("get_weather", items.get(3).get("name"));
        assertTrue(items.get(3).get("arguments").toString().contains("北京"));
        assertEquals("function_call_output", items.get(4).get("type"));
        assertEquals("call_1", items.get(4).get("call_id"));
        assertEquals("晴 25 度", items.get(4).get("output"));
        assertFalse(body.toString().contains("内部推理"), "ThinkingBlock 不回放给上游");
    }

    @Test
    @DisplayName("不发 temperature / top_p：推理模型会 400 拒绝这两个参数")
    void neverSendsSamplingParams() {
        GenerateOptions options = GenerateOptions.builder().temperature(0.7).topP(0.9).maxTokens(256)
            .reasoningEffort("high").build();

        Map<String, Object> body = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("hi"))),
            List.of(), options, false);

        assertFalse(body.containsKey("temperature"));
        assertFalse(body.containsKey("top_p"));
        assertEquals(256, body.get("max_output_tokens"));
        assertEquals(Map.of("effort", "high"), body.get("reasoning"));
        assertFalse(body.containsKey("stream"));
    }

    @Test
    void maxTokensBelowProtocolMinimumIsRaisedToTheFloor() {
        Map<String, Object> body = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("hi"))),
            List.of(), GenerateOptions.builder().maxTokens(8).build(), false);

        assertEquals(ResponsesRequestMapper.MIN_MAX_OUTPUT_TOKENS, body.get("max_output_tokens"));
    }

    @Test
    @DisplayName("工具与 tool_choice 的映射")
    @SuppressWarnings("unchecked")
    void translatesToolsAndChoice() {
        ToolSchema tool = ToolSchema.builder().name("certification_echo").description("回显")
            .parameters(Map.of("type", "object", "properties", Map.of("value", Map.of("type", "string"))))
            .strict(true).build();

        Map<String, Object> required = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("x"))),
            List.of(tool), GenerateOptions.builder().toolChoice(new ToolChoice.Required()).build(), true);
        List<Map<String, Object>> tools = (List<Map<String, Object>>) required.get("tools");

        assertEquals("function", tools.get(0).get("type"));
        assertEquals("certification_echo", tools.get(0).get("name"), "Responses 的工具名在顶层，不嵌套 function{}");
        assertEquals(Boolean.TRUE, tools.get(0).get("strict"));
        assertEquals("required", required.get("tool_choice"));
        assertEquals(Boolean.TRUE, required.get("stream"));

        Map<String, Object> specific = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("x"))),
            List.of(tool), GenerateOptions.builder().toolChoice(new ToolChoice.Specific("certification_echo")).build(),
            false);
        assertEquals(Map.of("type", "function", "name", "certification_echo"), specific.get("tool_choice"));

        Map<String, Object> noTools = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("x"))),
            List.of(), GenerateOptions.builder().toolChoice(new ToolChoice.Required()).build(), false);
        assertFalse(noTools.containsKey("tool_choice"), "没有工具时带 tool_choice 会被上游拒绝");
    }

    @Test
    @DisplayName("结构化输出走 text.format")
    @SuppressWarnings("unchecked")
    void translatesStructuredOutput() {
        JsonSchema schema = JsonSchema.builder().name("certification_result").strict(true)
            .schema(Map.of("type", "object")).build();

        Map<String, Object> body = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("x"))), List.of(),
            GenerateOptions.builder().responseFormat(ResponseFormat.jsonSchema(schema)).build(), false);
        Map<String, Object> format = (Map<String, Object>) ((Map<String, Object>) body.get("text")).get("format");

        assertEquals("json_schema", format.get("type"));
        assertEquals("certification_result", format.get("name"));
        assertEquals(Boolean.TRUE, format.get("strict"));
    }

    @Test
    @DisplayName("additionalBodyParams 最后注入，可显式覆盖")
    void additionalBodyParamsWinLast() {
        GenerateOptions options = GenerateOptions.builder().additionalBodyParam("temperature", 1)
            .additionalBodyParam("service_tier", "flex").build();

        Map<String, Object> body = mapper.toRequestBody("m", List.of(msg(MsgRole.USER, text("x"))), List.of(),
            options, false);

        assertEquals(1, body.get("temperature"));
        assertEquals("flex", body.get("service_tier"));
    }
}
