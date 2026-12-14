package com.richard.fyoung.customerwork.core.model.responses;

import io.agentscope.core.formatter.JsonSchema;
import io.agentscope.core.formatter.ResponseFormat;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolChoice;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实网关冒烟测试，<b>默认不跑</b>：只有设置了 {@code RESPONSES_LIVE_KEY} 才启用。
 *
 * <pre>
 * RESPONSES_LIVE_KEY=sk-... RESPONSES_LIVE_BASE_URL=http://host/path/v1 RESPONSES_LIVE_MODEL=gpt-6-luna
 * </pre>
 *
 * 请求参数刻意与上线认证探针（AgentScopeModelCertificationProbe）逐项一致，
 * 用来回答「认证真跑起来会不会过」。
 */
@EnabledIfEnvironmentVariable(named = "RESPONSES_LIVE_KEY", matches = ".+")
class OpenAIResponsesLiveSmokeTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private Model model() {
        return OpenAIResponsesChatModel.builder()
            .apiKey(System.getenv("RESPONSES_LIVE_KEY"))
            .baseUrl(System.getenv("RESPONSES_LIVE_BASE_URL"))
            .modelName(System.getenv("RESPONSES_LIVE_MODEL"))
            .generateOptions(GenerateOptions.builder().temperature(0.7).maxTokens(4096).build())
            .build();
    }

    private static Msg user(String text) {
        return Msg.builder().role(MsgRole.USER).textContent(text).build();
    }

    private static List<ContentBlock> content(List<ChatResponse> responses) {
        List<ContentBlock> all = new ArrayList<>();
        responses.forEach(r -> all.addAll(r.getContent()));
        return all;
    }

    @Test
    void streamingYieldsMultipleChunks() {
        List<ChatResponse> chunks = model().stream(List.of(user("请逐项输出 1 到 30，并在每个数字后添加逗号。")), List.of(),
            GenerateOptions.builder().stream(true).maxTokens(96).build()).collectList().block(TIMEOUT);
        System.out.println("[live] streaming chunks=" + chunks.size());
        assertTrue(chunks.size() >= 2);
    }

    /** 复刻认证的上下文窗口实测：大输入 + 8 token 输出额度（低于协议下限 16，需被抬升），要求回报输入 token 数。 */
    @Test
    void largeInputWithTinyOutputBudgetReportsUsage() {
        StringBuilder text = new StringBuilder("以下为上线认证的上下文窗口实测填充内容，请只回复 ok。");
        for (int i = 0; text.length() < 8192 * 3; i++) {
            text.append("seg").append(i).append(' ');
        }
        List<ChatResponse> responses = model().stream(List.of(user(text.toString())), List.of(),
            GenerateOptions.builder().stream(false).maxTokens(8).build()).collectList().block(TIMEOUT);
        int inputTokens = responses.stream().filter(r -> r.getUsage() != null)
            .mapToInt(r -> r.getUsage().getInputTokens()).max().orElse(0);
        System.out.println("[live] context probe inputTokens=" + inputTokens);
        assertTrue(inputTokens > 0);
    }

    @Test
    void forcedToolCallWorksWithDefaultReasoning() {
        ToolSchema tool = ToolSchema.builder().name("certification_echo").description("回显认证值")
            .parameters(Map.of("type", "object", "properties", Map.of("value", Map.of("type", "string")),
                "required", List.of("value"), "additionalProperties", false)).strict(true).build();
        List<ChatResponse> responses = model().stream(List.of(user("必须调用 certification_echo，并把 value 设为 ok。")),
            List.of(tool), GenerateOptions.builder().stream(false).maxTokens(64)
                .toolChoice(new ToolChoice.Required()).build()).collectList().block(TIMEOUT);
        System.out.println("[live] tool call blocks=" + content(responses));
        assertTrue(content(responses).stream().anyMatch(b -> b instanceof ToolUseBlock use
            && "certification_echo".equals(use.getName())));
    }

    @Test
    void structuredOutputWorks() {
        JsonSchema schema = JsonSchema.builder().name("certification_result").description("模型认证结构化输出")
            .schema(Map.of("type", "object", "properties", Map.of("status", Map.of("type", "string", "enum", List.of("ok"))),
                "required", List.of("status"), "additionalProperties", false)).strict(true).build();
        List<ChatResponse> responses = model().stream(List.of(user("返回 status=ok。不要输出其它字段。")), List.of(),
            GenerateOptions.builder().stream(false).maxTokens(32).responseFormat(ResponseFormat.jsonSchema(schema)).build())
            .collectList().block(TIMEOUT);
        StringBuilder text = new StringBuilder();
        content(responses).forEach(b -> {
            if (b instanceof TextBlock t) {
                text.append(t.getText());
            }
        });
        System.out.println("[live] structured text=" + text);
        assertTrue(text.toString().contains("\"status\""));
    }

    @Test
    void multiTurnToolLoopReplaysHistory() {
        Model model = model();
        ToolSchema tool = ToolSchema.builder().name("get_weather").description("查询城市天气")
            .parameters(Map.of("type", "object", "properties", Map.of("city", Map.of("type", "string")),
                "required", List.of("city"))).build();
        List<Msg> history = new ArrayList<>(List.of(user("北京今天天气怎么样？必须用工具查。")));
        GenerateOptions options = GenerateOptions.builder().stream(true).build();

        List<ChatResponse> first = model.stream(history, List.of(tool), options).collectList().block(TIMEOUT);
        ToolUseBlock use = (ToolUseBlock) content(first).stream().filter(b -> b instanceof ToolUseBlock)
            .findFirst().orElseThrow();
        history.add(Msg.builder().role(MsgRole.ASSISTANT).content(List.of(use)).build());
        history.add(Msg.builder().role(MsgRole.TOOL)
            .content(List.of(ToolResultBlock.of(use.getId(), use.getName(),
                TextBlock.builder().text("晴，25 度").build()))).build());

        List<ChatResponse> second = model.stream(history, List.of(tool), options).collectList().block(TIMEOUT);
        StringBuilder text = new StringBuilder();
        content(second).forEach(b -> {
            if (b instanceof TextBlock t) {
                text.append(t.getText());
            }
        });
        System.out.println("[live] final answer=" + text);
        assertFalse(text.toString().isBlank());
        assertTrue(text.toString().contains("25"));
    }
}
