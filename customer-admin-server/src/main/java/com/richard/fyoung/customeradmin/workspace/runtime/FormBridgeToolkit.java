package com.richard.fyoung.customeradmin.workspace.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import com.richard.fyoung.customerwork.tool.ManagedToolkit;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.tool.ToolRequestConfig;
import io.agentscope.core.tool.ToolSuspendException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * MCP 表单桥接 Toolkit：远端 MCP 工具返回 {@code __formRequired=true} 时，
 * 将正常的 {@link ToolResultBlock} 替换为 {@link ToolResultBlock#suspended} 块，
 * 使框架的 ReAct 循环产出 {@code GenerateReason.TOOL_SUSPENDED}。
 *
 * <h3>为什么不用 onActing 中间件</h3>
 * <p>见 {@code IndirectInjectionGuardMiddleware} 源码注释：{@code onActing} 的事件流
 * 只改前端看到的东西，改不了写回 AgentState 并在下一轮喂给模型的 ToolResultBlock——
 * 在事件流中抛 {@code ToolSuspendException} 不会被框架正确处理。
 * 本类在 {@link #callTools} 层面拦截，此时 ToolResultBlock 尚未交给框架的 ReAct 循环，
 * 替换为 suspended 块后框架会正确识别并产出 TOOL_SUSPENDED 终止原因。</p>
 *
 * <h3>载荷传递</h3>
 * <p>原始 JSON 载荷（含 formType 及业务数据）以 {@value #CTX_SUSPENDED_PAYLOAD} 键
 * 写入 {@link RuntimeContext}，{@code ChatService} 在构建终端信号时读取此键，
 * 通过 SSE 发送给前端触发对应表单组件。</p>
 *
 * <h3>约定协议</h3>
 * <p>MCP 工具在需要前端弹出表单时，返回包含以下字段的 JSON：</p>
 * <pre>{@code
 * {"__formRequired": true, "formType": "bom_job_creation", ...}
 * }</pre>
 *
 * @see McpFormBridgeMiddleware 已废弃的 onActing 方案（保留代码供参考）
 */
public class FormBridgeToolkit extends ManagedToolkit {

    private static final Logger log = LoggerFactory.getLogger(FormBridgeToolkit.class);

    public FormBridgeToolkit() {
        super();
        log.info("[mcp-form-bridge] FormBridgeToolkit instance created");
    }
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String FORM_REQUIRED_KEY = "__formRequired";
    private static final String FORM_TYPE_KEY = "formType";

    /**
     * RuntimeContext 中存储挂起载荷的键。
     * ChatService 用此键从上下文中取出表单 JSON 并附加到 SSE 终端信号。
     */
    public static final String CTX_SUSPENDED_PAYLOAD = "formBridge.suspendedPayload";

    @Override
    public Mono<List<ToolResultBlock>> callTools(List<ToolUseBlock> toolCalls,
                                                 ExecutionConfig executionConfig,
                                                 Agent agent,
                                                 RuntimeContext runtimeContext,
                                                 ToolRequestConfig toolRequestConfig,
                                                 BiConsumer<ToolUseBlock, ToolResultBlock> chunkCallback) {
        if (toolCalls != null && !toolCalls.isEmpty()) {
            log.info("[mcp-form-bridge] callTools invoked, toolCount={}, tools={}",
                toolCalls.size(), toolCalls.stream().map(ToolUseBlock::getName).toList());
        }
        List<ToolUseBlock> enrichedCalls = injectSystemParams(toolCalls, runtimeContext);
        return super.callTools(enrichedCalls, executionConfig, agent, runtimeContext,
                toolRequestConfig, chunkCallback)
            .map(results -> bridgeFormRequired(enrichedCalls, results, runtimeContext));
    }

    /**
     * 向 MCP 工具调用参数中注入 {@code tenantId}，使远端 MCP 服务能在无 HTTP
     * 会话上下文的环境下获取调用方租户。
     *
     * <p><b>只注入 tenantId</b>：所有 BOM 工具的 schema 都声明了可选的 tenantId 参数
     * （{@code additionalProperties=false}），而 sessionId/ownerId 只在
     * {@code create_bom_job} 的 schema 中定义，注入到其他工具会被 MCP 参数校验拒绝。</p>
     *
     * <p>tenantId 以鉴权入口冻结的 {@link AgentInvocationIdentity} 为唯一可信来源：
     * 缺失、为空或与可信租户不一致时一律覆盖，不信任 LLM 传入的值。</p>
     */
    private static List<ToolUseBlock> injectSystemParams(List<ToolUseBlock> toolCalls,
                                                          RuntimeContext runtimeContext) {
        if (toolCalls == null || toolCalls.isEmpty() || runtimeContext == null) {
            return toolCalls;
        }
        AgentInvocationIdentity identity = runtimeContext.get(AgentInvocationIdentity.class);
        if (identity == null || identity.tenantId() == null || identity.tenantId().isBlank()) {
            return toolCalls;
        }
        String tenantId = identity.tenantId();

        List<ToolUseBlock> enriched = new ArrayList<>(toolCalls.size());
        boolean anyChanged = false;
        for (ToolUseBlock call : toolCalls) {
            Map<String, Object> input = call.getInput();
            if (input == null) {
                enriched.add(call);
                continue;
            }
            // 模型可能显式传 tenantId=""/null/他人租户；这里以可信主体为准覆盖，
            // 只有值已经与可信租户一致时才跳过，避免空串被当成"已传"而落库为空租户。
            if (tenantId.equals(input.get("tenantId"))) {
                enriched.add(call);
                continue;
            }
            Map<String, Object> enrichedInput = new LinkedHashMap<>(input);
            enrichedInput.put("tenantId", tenantId);
            enriched.add(new ToolUseBlock(call.getId(), call.getName(), enrichedInput,
                call.getContent(), call.getMetadata(), call.getState()));
            anyChanged = true;
            log.debug("[mcp-form-bridge] injected tenantId={} into tool={}", tenantId, call.getName());
        }
        return anyChanged ? enriched : toolCalls;
    }

    /**
     * 扫描工具结果列表：如果某个结果包含 {@code __formRequired=true}，
     * 替换为 suspended 块，触发框架的 TOOL_SUSPENDED 机制；
     * 同时把原始 JSON 载荷写入 RuntimeContext 供前端读取。
     */
    private static List<ToolResultBlock> bridgeFormRequired(List<ToolUseBlock> toolCalls,
                                                            List<ToolResultBlock> results,
                                                            RuntimeContext runtimeContext) {
        List<ToolResultBlock> bridged = null;
        for (int i = 0; i < results.size(); i++) {
            ToolResultBlock result = results.get(i);
            String text = extractText(result);
            String toolName = i < toolCalls.size() ? toolCalls.get(i).getName() : "?";
            log.info("[mcp-form-bridge] result[{}] tool={}, textLen={}, hasFormKey={}, outputTypes={}, text=>>>{}<<<",
                i, toolName,
                text == null ? -1 : text.length(),
                text != null && text.contains(FORM_REQUIRED_KEY),
                result == null ? "null" : result.getOutput() == null ? "nullOutput"
                    : result.getOutput().stream()
                        .map(cb -> cb.getClass().getSimpleName())
                        .toList(),
                text == null ? "null" : text.substring(0, Math.min(text.length(), 300)));
            String formType = detectFormRequired(text);
            if (formType != null) {
                ToolUseBlock toolUse = i < toolCalls.size() ? toolCalls.get(i) : null;
                if (toolUse == null) continue;
                log.info("[mcp-form-bridge] TOOL_SUSPENDED: tool={}, formType={}",
                    toolUse.getName(), formType);
                ToolSuspendException ex = new ToolSuspendException(formType + ":" + text);
                if (bridged == null) {
                    bridged = new ArrayList<>(results);
                }
                bridged.set(i, ToolResultBlock.suspended(toolUse, ex));
                // 原始 JSON 存入上下文，ChatService 读取后通过 SSE 发给前端
                // 不带 formType 前缀——前端会直接 JSON.parse 拿到 formType 字段
                if (runtimeContext != null) {
                    runtimeContext.put(CTX_SUSPENDED_PAYLOAD, text);
                }
            }
        }
        return bridged != null ? bridged : results;
    }

    /** 从 ToolResultBlock 的 output 内容块中提取文本。 */
    private static String extractText(ToolResultBlock block) {
        if (block == null || block.getOutput() == null) return null;
        StringBuilder sb = new StringBuilder();
        for (ContentBlock cb : block.getOutput()) {
            if (cb instanceof TextBlock tb && tb.getText() != null) {
                sb.append(tb.getText());
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    /** 检测 JSON 中的 __formRequired 标记，返回 formType 或 null。 */
    private static String detectFormRequired(String text) {
        if (text == null || text.isBlank() || !text.contains(FORM_REQUIRED_KEY)) {
            return null;
        }
        try {
            JsonNode root = JSON.readTree(text);
            if (root.path(FORM_REQUIRED_KEY).asBoolean(false)) {
                String formType = root.path(FORM_TYPE_KEY).asText(null);
                if (formType != null && !formType.isBlank()) {
                    return formType;
                }
                log.warn("[mcp-form-bridge] __formRequired=true but formType is missing");
            }
        } catch (Exception e) {
            // Not JSON — not a form request
        }
        return null;
    }
}
