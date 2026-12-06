package com.richard.fyoung.customeradmin.workspace.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.tool.ToolSuspendException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * MCP 工具 → TOOL_SUSPENDED 桥接中间件。
 *
 * <p>MCP 工具跑在远端进程（如 bom-server），无法在本 JVM 中抛 {@link ToolSuspendException}。
 * 本中间件在 {@code onActing} 阶段拦截工具执行结果：如果返回的 JSON 包含
 * {@code "__formRequired":true}，则抛出 {@code ToolSuspendException}，
 * 触发框架的 TOOL_SUSPENDED 机制，前端据此渲染对应的表单组件。</p>
 *
 * <h3>约定协议</h3>
 * <p>MCP 工具在需要用户填写表单时，返回 JSON：</p>
 * <pre>{@code
 * {
 *   "__formRequired": true,
 *   "formType": "bom_job_creation",
 *   "message": "请在表单中填写 BOM 任务信息",
 *   "defaults": { ... }
 * }
 * }</pre>
 *
 * <p>中间件检测到此标记后，以 {@code formType:原始JSON} 为 reason 抛出
 * {@code ToolSuspendException}。前端解析 reason 中的 formType 渲染对应组件。</p>
 *
 * @author AI
 * @see ToolSuspendException
 */
final class McpFormBridgeMiddleware implements MiddlewareBase {

    private static final Logger log = LoggerFactory.getLogger(McpFormBridgeMiddleware.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String FORM_REQUIRED_KEY = "__formRequired";
    private static final String FORM_TYPE_KEY = "formType";

    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
                                      Function<ActingInput, Flux<AgentEvent>> next) {
        // 累积每个 toolCallId 的结果文本片段，在 ToolResultEndEvent 时检查
        Map<String, StringBuilder> resultBuffers = new ConcurrentHashMap<>();

        return next.apply(input).doOnNext(event -> {
            if (event instanceof ToolResultTextDeltaEvent delta && delta.getToolCallId() != null) {
                resultBuffers.computeIfAbsent(delta.getToolCallId(), k -> new StringBuilder())
                    .append(delta.getDelta());
            }
        }).concatMap(event -> {
            if (event instanceof ToolResultEndEvent endEvent) {
                String toolCallId = endEvent.getToolCallId();
                StringBuilder buffer = toolCallId != null ? resultBuffers.remove(toolCallId) : null;
                String resultText = buffer != null ? buffer.toString() : "";
                String formType = detectFormRequired(resultText);
                if (formType != null) {
                    log.info("[mcp-form-bridge] TOOL_SUSPENDED triggered: tool={}, formType={}",
                        endEvent.getToolCallName(), formType);
                    // 以 formType:原始结果JSON 作为 reason，前端可解析出 formType 和完整上下文
                    return Flux.error(new ToolSuspendException(formType + ":" + resultText));
                }
            }
            return Flux.just(event);
        });
    }

    /**
     * 检测工具结果 JSON 中是否包含 {@code __formRequired: true}。
     *
     * @return formType 值，或 null（不需要表单）
     */
    private static String detectFormRequired(String resultText) {
        if (resultText == null || resultText.isBlank()
                || !resultText.contains(FORM_REQUIRED_KEY)) {
            return null;
        }
        try {
            JsonNode root = JSON.readTree(resultText);
            if (root.path(FORM_REQUIRED_KEY).asBoolean(false)) {
                String formType = root.path(FORM_TYPE_KEY).asText(null);
                if (formType != null && !formType.isBlank()) {
                    return formType;
                }
                log.warn("[mcp-form-bridge] __formRequired=true but formType is missing");
            }
        } catch (Exception e) {
            // 不是 JSON 或解析失败：不是表单请求，原样透传
        }
        return null;
    }
}
