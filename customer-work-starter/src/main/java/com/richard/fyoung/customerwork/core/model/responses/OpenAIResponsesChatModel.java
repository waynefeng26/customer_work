package com.richard.fyoung.customerwork.core.model.responses;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 走 OpenAI <b>Responses API</b>（{@code POST {baseUrl}/responses}）的模型实现。
 *
 * <h3>为什么要自己实现</h3>
 * <p>AgentScope 2.0.5 的 OpenAI 扩展只有 Chat Completions 客户端。而新一代推理模型
 * （如网关上的 gpt-6-luna / gpt-6.1-terra）在 {@code /v1/chat/completions} 上
 * <b>不允许同时开推理和函数工具</b>（400：{@code Function tools with reasoning_effort are not supported ...
 * use /v1/responses}），要「既推理又调工具」只能走 Responses。</p>
 *
 * <p>实现框架的 {@link Model} 接口即可无缝接入 ReActAgent；请求 / 响应的翻译分别在
 * {@link ResponsesRequestMapper} 与 {@link ResponsesResponseMapper}。</p>
 *
 * <p>错误只以 {@link ResponsesApiException} 抛出，消息里不含请求头，可以安全进日志和认证报告。</p>
 */
public final class OpenAIResponsesChatModel implements Model {

    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    /** Responses 端点路径；探活器与模型共用这一处，避免两份字面量漂移。 */
    public static final String RESPONSES_PATH = "/responses";
    private static final MediaType JSON = MediaType.get("application/json");
    private static final int MAX_ERROR_BODY_LENGTH = 500;

    /** 建连超时；读超时同时充当流式的空闲超时（两个事件之间最长等多久）。 */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

    private final String apiKey;
    private final String modelName;
    private final String endpoint;
    private final boolean stream;
    private final GenerateOptions defaultOptions;
    private final int contextWindowSize;
    private final OkHttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ResponsesRequestMapper requestMapper = new ResponsesRequestMapper(mapper);
    private final ResponsesResponseMapper responseMapper = new ResponsesResponseMapper(mapper);

    private OpenAIResponsesChatModel(Builder builder) {
        this.apiKey = builder.apiKey;
        this.modelName = builder.modelName;
        this.endpoint = appendPath(StringUtils.hasText(builder.baseUrl) ? builder.baseUrl : DEFAULT_BASE_URL);
        this.stream = builder.stream;
        this.defaultOptions = builder.generateOptions;
        this.contextWindowSize = builder.contextWindowSize == null ? 0 : builder.contextWindowSize;
        OkHttpClient.Builder client = new OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT)
            .readTimeout(READ_TIMEOUT)
            .writeTimeout(READ_TIMEOUT)
            .followRedirects(false)
            .followSslRedirects(false);
        if (builder.interceptor != null) {
            client.addInterceptor(builder.interceptor);
        }
        this.httpClient = client.build();
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        GenerateOptions effective = options == null ? defaultOptions
            : defaultOptions == null ? options : GenerateOptions.mergeOptions(options, defaultOptions);
        boolean streaming = effective != null && effective.getStream() != null ? effective.getStream() : stream;
        Map<String, Object> body = requestMapper.toRequestBody(modelName, messages, tools, effective, streaming);
        return Flux.<ChatResponse>create(sink -> {
            Call call = null;
            try {
                call = httpClient.newCall(buildRequest(body, effective));
                Call current = call;
                sink.onDispose(current::cancel);
                try (Response response = call.execute()) {
                    ResponseBody responseBody = response.body();
                    if (!response.isSuccessful()) {
                        String text = responseBody == null ? "" : responseBody.string();
                        throw new ResponsesApiException(response.code(),
                            "HTTP " + response.code() + ": " + truncate(text));
                    }
                    if (streaming) {
                        readStream(responseBody, sink);
                    } else {
                        sink.next(responseMapper.toChatResponse(mapper.readTree(responseBody.string())));
                    }
                }
                sink.complete();
            } catch (IOException e) {
                // 订阅方取消时 call.cancel() 会让阻塞读抛 IOException，此时不必再向已释放的 sink 报错
                if (!sink.isCancelled()) {
                    sink.error(new ResponsesApiException(0, "responses request failed: " + e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + truncate(e.getMessage()))));
                }
            } catch (RuntimeException e) {
                if (!sink.isCancelled()) {
                    sink.error(e);
                }
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private void readStream(ResponseBody body, reactor.core.publisher.FluxSink<ChatResponse> sink)
            throws IOException {
        ResponsesResponseMapper.StreamState state = responseMapper.newStream();
        StringBuilder data = new StringBuilder();
        okio.BufferedSource source = body.source();
        String line;
        while (!sink.isCancelled() && (line = source.readUtf8Line()) != null) {
            if (line.startsWith("data:")) {
                if (data.length() > 0) {
                    data.append('\n');
                }
                data.append(line.substring(5).trim());
            } else if (line.isEmpty() && data.length() > 0) {
                dispatch(state, data.toString(), sink);
                data.setLength(0);
            }
        }
        if (data.length() > 0) {
            dispatch(state, data.toString(), sink);
        }
    }

    private void dispatch(ResponsesResponseMapper.StreamState state, String payload,
                          reactor.core.publisher.FluxSink<ChatResponse> sink) throws IOException {
        if ("[DONE]".equals(payload)) {
            return;
        }
        JsonNode event = mapper.readTree(payload);
        for (ChatResponse chunk : state.onEvent(event)) {
            sink.next(chunk);
        }
    }

    private Request buildRequest(Map<String, Object> body, GenerateOptions options) throws IOException {
        HttpUrl url = HttpUrl.parse(endpoint);
        if (url == null) {
            throw new IllegalArgumentException("invalid responses endpoint");
        }
        HttpUrl.Builder urlBuilder = url.newBuilder();
        if (options != null && options.getAdditionalQueryParams() != null) {
            options.getAdditionalQueryParams().forEach(urlBuilder::addQueryParameter);
        }
        Request.Builder request = new Request.Builder()
            .url(urlBuilder.build())
            .header("Content-Type", "application/json")
            .post(RequestBody.create(mapper.writeValueAsString(body), JSON));
        if (StringUtils.hasText(apiKey)) {
            request.header("Authorization", "Bearer " + apiKey);
        }
        if (options != null && options.getAdditionalHeaders() != null) {
            options.getAdditionalHeaders().forEach(request::header);
        }
        return request.build();
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    @Override
    public boolean supportsNativeStructuredOutput() {
        return true;
    }

    @Override
    public boolean supportsNativeStructuredOutputWithTools() {
        return true;
    }

    @Override
    public boolean supportsToolChoiceSpecific() {
        return true;
    }

    /** 声明值优先；没声明就交回框架默认（与 OpenAIChatModel 对「未知」的处理一致，不把未知写成 0 以外的值）。 */
    @Override
    public int getContextWindowSize() {
        return contextWindowSize > 0 ? contextWindowSize : Model.super.getContextWindowSize();
    }

    /** baseUrl 去掉末尾 '/'；已经带 /responses 的不重复拼接。 */
    static String appendPath(String baseUrl) {
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.endsWith(RESPONSES_PATH) ? trimmed : trimmed + RESPONSES_PATH;
    }

    private static String truncate(String text) {
        if (text == null) {
            return "unknown error";
        }
        return text.length() > MAX_ERROR_BODY_LENGTH ? text.substring(0, MAX_ERROR_BODY_LENGTH) + "..." : text;
    }

    public static final class Builder {

        private String apiKey;
        private String modelName;
        private String baseUrl;
        private boolean stream;
        private GenerateOptions generateOptions;
        private Integer contextWindowSize;
        private Interceptor interceptor;

        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public Builder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        public Builder generateOptions(GenerateOptions generateOptions) {
            this.generateOptions = generateOptions;
            return this;
        }

        public Builder contextWindowSize(Integer contextWindowSize) {
            this.contextWindowSize = contextWindowSize;
            return this;
        }

        /** 包内测试用：通过拦截器离线验证请求契约。 */
        Builder interceptor(Interceptor interceptor) {
            this.interceptor = interceptor;
            return this;
        }

        public OpenAIResponsesChatModel build() {
            if (!StringUtils.hasText(modelName)) {
                throw new IllegalArgumentException("modelName must not be blank");
            }
            return new OpenAIResponsesChatModel(this);
        }
    }
}
