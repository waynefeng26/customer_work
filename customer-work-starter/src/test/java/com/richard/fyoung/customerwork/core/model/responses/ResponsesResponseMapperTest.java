package com.richard.fyoung.customerwork.core.model.responses;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Responses 返回（整包 / SSE 事件）→ ChatResponse 的翻译契约。 */
class ResponsesResponseMapperTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ResponsesResponseMapper mapper = new ResponsesResponseMapper(json);

    @Test
    @DisplayName("整包：reasoning 摘要 / 文本 / 工具调用 / usage 全部翻译")
    void mapsFullResponse() throws Exception {
        ChatResponse response = mapper.toChatResponse(json.readTree("""
            {"id":"resp_1","status":"completed","output":[
              {"type":"reasoning","summary":[{"type":"summary_text","text":"先查天气"}]},
              {"type":"message","content":[{"type":"output_text","text":"好的"}]},
              {"type":"function_call","call_id":"call_9","name":"get_weather","arguments":"{\\"city\\":\\"北京\\"}"}],
             "usage":{"input_tokens":12,"output_tokens":30,
               "input_tokens_details":{"cached_tokens":4},"output_tokens_details":{"reasoning_tokens":7}}}
            """));

        assertEquals("resp_1", response.getId());
        assertEquals("tool_calls", response.getFinishReason());
        assertInstanceOf(ThinkingBlock.class, response.getContent().get(0));
        assertEquals("好的", ((TextBlock) response.getContent().get(1)).getText());
        ToolUseBlock use = (ToolUseBlock) response.getContent().get(2);
        assertEquals("call_9", use.getId());
        assertEquals("get_weather", use.getName());
        assertEquals("北京", use.getInput().get("city"));
        assertEquals(12, response.getUsage().getInputTokens());
        assertEquals(30, response.getUsage().getOutputTokens());
        assertEquals(4, response.getUsage().getCachedTokens());
        assertEquals(7, response.getUsage().getReasoningTokens());
    }

    @Test
    @DisplayName("整包：额度被推理耗尽（incomplete）按 length 结束；参数不是合法 JSON 时标记畸形而不是抛异常")
    void mapsIncompleteAndMalformedArguments() throws Exception {
        ChatResponse incomplete = mapper.toChatResponse(json.readTree("""
            {"id":"r","status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[]}
            """));
        assertEquals("length", incomplete.getFinishReason());

        ChatResponse malformed = mapper.toChatResponse(json.readTree("""
            {"id":"r","status":"completed","output":[
              {"type":"function_call","call_id":"c","name":"t","arguments":"{not json"}]}
            """));
        ToolUseBlock use = (ToolUseBlock) malformed.getContent().get(0);
        assertTrue(use.hasMalformedArguments());
    }

    @Test
    @DisplayName("整包：failed 状态抛 ResponsesApiException")
    void failedResponseThrows() throws Exception {
        ResponsesApiException e = assertThrows(ResponsesApiException.class, () ->
            mapper.toChatResponse(json.readTree("{\"status\":\"failed\",\"error\":{\"message\":\"boom\"}}")));
        assertEquals("boom", e.getMessage());
    }

    @Test
    @DisplayName("流式：文本增量逐片发出，工具调用在 output_item.done 整条发出，completed 带 usage")
    void mapsStreamEvents() throws Exception {
        ResponsesResponseMapper.StreamState state = mapper.newStream();
        List<ChatResponse> chunks = new ArrayList<>();
        for (String event : List.of(
            "{\"type\":\"response.created\",\"response\":{\"id\":\"resp_s\"}}",
            "{\"type\":\"response.output_text.delta\",\"delta\":\"你\"}",
            "{\"type\":\"response.output_text.delta\",\"delta\":\"好\"}",
            "{\"type\":\"response.function_call_arguments.delta\",\"delta\":\"{\\\"a\\\"\"}",
            "{\"type\":\"response.output_item.done\",\"item\":{\"type\":\"function_call\",\"call_id\":\"c1\","
                + "\"name\":\"echo\",\"arguments\":\"{\\\"value\\\":\\\"ok\\\"}\"}}",
            "{\"type\":\"response.completed\",\"response\":{\"id\":\"resp_s\",\"status\":\"completed\","
                + "\"output\":[],\"usage\":{\"input_tokens\":5,\"output_tokens\":6}}}")) {
            chunks.addAll(state.onEvent(json.readTree(event)));
        }

        assertEquals(4, chunks.size(), "两段文本 + 一次工具调用 + 一个收尾分片；参数增量事件不单独发出");
        assertEquals("你", ((TextBlock) chunks.get(0).getContent().get(0)).getText());
        assertEquals("好", ((TextBlock) chunks.get(1).getContent().get(0)).getText());
        ToolUseBlock use = (ToolUseBlock) chunks.get(2).getContent().get(0);
        assertEquals("echo", use.getName());
        assertEquals("ok", use.getInput().get("value"));
        ChatResponse last = chunks.get(3);
        assertTrue(last.getContent().isEmpty());
        assertEquals("tool_calls", last.getFinishReason());
        assertEquals(5, last.getUsage().getInputTokens());
        assertEquals("resp_s", last.getId());
    }

    @Test
    @DisplayName("流式：整条流没有任何内容事件时，退回 completed 里的整包内容")
    void fallsBackToCompletedPayload() throws Exception {
        ResponsesResponseMapper.StreamState state = mapper.newStream();

        List<ChatResponse> chunks = state.onEvent(json.readTree("""
            {"type":"response.completed","response":{"id":"r","status":"completed",
              "output":[{"type":"message","content":[{"type":"output_text","text":"整包"}]}]}}
            """));

        assertEquals(1, chunks.size());
        assertEquals("整包", ((TextBlock) chunks.get(0).getContent().get(0)).getText());
    }

    @Test
    @DisplayName("流式：response.failed / error 事件抛异常")
    void streamErrorsThrow() throws Exception {
        ResponsesResponseMapper.StreamState state = mapper.newStream();
        assertThrows(ResponsesApiException.class, () -> state.onEvent(json.readTree(
            "{\"type\":\"response.failed\",\"response\":{\"error\":{\"message\":\"x\"}}}")));
        assertThrows(ResponsesApiException.class, () -> state.onEvent(json.readTree(
            "{\"type\":\"error\",\"message\":\"y\"}")));
    }
}
