package com.richard.fyoung.customerwork.core.model.responses;

import com.richard.fyoung.customerwork.core.constant.ModelProviders;
import com.richard.fyoung.customerwork.infra.config.ChatModelFactory;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolChoice;
import io.agentscope.core.model.ToolSchema;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 模型端到端（拦截器离线）：请求契约、非流式、流式、错误不泄露密钥、工厂接入。 */
class OpenAIResponsesChatModelTest {

    private static final MediaType JSON = MediaType.get("application/json");
    private static final MediaType SSE = MediaType.get("text/event-stream");
    private static final List<Msg> HI = List.of(
        Msg.builder().role(MsgRole.USER).textContent("hi").build());

    private OpenAIResponsesChatModel model(Interceptor interceptor) {
        return OpenAIResponsesChatModel.builder().apiKey("sk-secret").modelName("gpt-6-luna")
            .baseUrl("http://gateway.test/wlzsj/v1/").interceptor(interceptor).build();
    }

    private Response respond(Request request, int code, MediaType type, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
            .message("test").body(ResponseBody.create(body, type)).build();
    }

    private String bodyOf(Request request) throws Exception {
        Buffer buffer = new Buffer();
        request.body().writeTo(buffer);
        return buffer.readUtf8();
    }

    @Test
    @DisplayName("非流式：请求发到 {base}/responses，带 Bearer；返回被翻译成 ChatResponse")
    void nonStreamingRoundTrip() throws Exception {
        AtomicReference<Request> captured = new AtomicReference<>();
        AtomicReference<String> sentBody = new AtomicReference<>();
        Model model = model(chain -> {
            captured.set(chain.request());
            try {
                sentBody.set(bodyOf(chain.request()));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return respond(chain.request(), 200, JSON, """
                {"id":"resp_1","status":"completed","output":[
                  {"type":"function_call","call_id":"c1","name":"certification_echo","arguments":"{\\"value\\":\\"ok\\"}"}]}
                """);
        });
        ToolSchema tool = ToolSchema.builder().name("certification_echo").description("echo")
            .parameters(Map.of("type", "object", "properties", Map.of("value", Map.of("type", "string")))).build();

        List<ChatResponse> responses = model.stream(HI, List.of(tool),
            GenerateOptions.builder().stream(false).maxTokens(64).toolChoice(new ToolChoice.Required()).build())
            .collectList().block(Duration.ofSeconds(5));

        assertEquals("http://gateway.test/wlzsj/v1/responses", captured.get().url().toString());
        assertEquals("Bearer sk-secret", captured.get().header("Authorization"));
        assertTrue(sentBody.get().contains("\"tool_choice\":\"required\""));
        assertTrue(sentBody.get().contains("\"max_output_tokens\":64"));
        assertFalse(sentBody.get().contains("\"stream\""));
        assertEquals(1, responses.size());
        ToolUseBlock use = assertInstanceOf(ToolUseBlock.class, responses.get(0).getContent().get(0));
        assertEquals("certification_echo", use.getName());
    }

    @Test
    @DisplayName("流式：SSE 事件被切成多个分片，文本增量按序到达")
    void streamingRoundTrip() {
        String sse = """
            event: response.created
            data: {"type":"response.created","response":{"id":"resp_s"}}

            event: response.output_text.delta
            data: {"type":"response.output_text.delta","delta":"你"}

            event: response.output_text.delta
            data: {"type":"response.output_text.delta","delta":"好"}

            event: response.completed
            data: {"type":"response.completed","response":{"status":"completed","output":[],"usage":{"input_tokens":3,"output_tokens":2}}}

            """;
        AtomicReference<String> sentBody = new AtomicReference<>();
        Model model = model(chain -> {
            try {
                sentBody.set(bodyOf(chain.request()));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return respond(chain.request(), 200, SSE, sse);
        });

        List<ChatResponse> chunks = model.stream(HI, List.of(), GenerateOptions.builder().stream(true).build())
            .collectList().block(Duration.ofSeconds(5));

        assertTrue(sentBody.get().contains("\"stream\":true"));
        assertEquals(3, chunks.size());
        assertEquals("你", ((TextBlock) chunks.get(0).getContent().get(0)).getText());
        assertEquals("好", ((TextBlock) chunks.get(1).getContent().get(0)).getText());
        assertEquals(3, chunks.get(2).getUsage().getInputTokens());
        assertEquals("stop", chunks.get(2).getFinishReason());
    }

    @Test
    @DisplayName("HTTP 错误：异常带状态码和上游正文，但绝不含 API Key")
    void httpErrorDoesNotLeakKey() {
        Model model = model(chain -> respond(chain.request(), 400, JSON,
            "{\"error\":{\"message\":\"Unsupported parameter: 'temperature'\"}}"));

        Throwable error = assertThrows(RuntimeException.class, () ->
            model.stream(HI, List.of(), GenerateOptions.builder().stream(false).build())
                .collectList().block(Duration.ofSeconds(5)));

        ResponsesApiException cause = (ResponsesApiException) (error instanceof ResponsesApiException
            ? error : error.getCause());
        assertEquals(400, cause.getStatusCode());
        assertTrue(cause.getMessage().contains("temperature"));
        assertFalse(cause.getMessage().contains("sk-secret"));
    }

    @Test
    @DisplayName("工厂：openai-responses 构建出 Responses 模型，声明的上下文窗口生效")
    void factoryBuildsResponsesModel() {
        Model model = ChatModelFactory.build(ModelProviders.OPENAI_RESPONSES, "gpt-6-luna", "sk-x",
            "http://gateway.test/v1", false, GenerateOptions.builder().build(), null, null, 1_048_576);

        assertInstanceOf(OpenAIResponsesChatModel.class, model);
        assertEquals("gpt-6-luna", model.getModelName());
        assertEquals(1_048_576, model.getContextWindowSize());
        assertTrue(model.supportsNativeStructuredOutput());
    }

    @Test
    @DisplayName("baseUrl 拼接：去末尾斜杠，已带 /responses 不重复")
    void endpointNormalization() {
        assertEquals("https://a.test/v1/responses", OpenAIResponsesChatModel.appendPath("https://a.test/v1/"));
        assertEquals("https://a.test/v1/responses", OpenAIResponsesChatModel.appendPath("https://a.test/v1/responses"));
        assertEquals("https://a.test/responses", OpenAIResponsesChatModel.appendPath("https://a.test"));
    }
}
