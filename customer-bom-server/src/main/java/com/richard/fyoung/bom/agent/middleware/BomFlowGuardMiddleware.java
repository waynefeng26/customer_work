package com.richard.fyoung.bom.agent.middleware;

import com.richard.fyoung.bom.config.BomProperties;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * BOM 流程守卫中间件（Harness 控制面第 2 层：代码强制）。
 *
 * <p>利用 {@link MiddlewareBase} 的 hook 位实现三类硬约束，不可被 LLM 绕过：</p>
 * <ol>
 *   <li><b>顺序硬校验（onActing）</b>：确保工具按 SOP 顺序调用。
 *       例如"未调用 parseBomFile 前，拒绝执行 runDeterministicMatch"。
 *       原 Dify 的不可违反边在此变成代码断言。</li>
 *   <li><b>步数预算熔断（onAgent）</b>：整次运行的推理轮次上限，
 *       超限后强制结束并返回错误，防止 LLM 死循环。</li>
 *   <li><b>动态上下文注入（onSystemPrompt）</b>：每轮推理前注入当前任务状态、
 *       已完成步骤等业务上下文，确保 LLM 始终看到最新事实。</li>
 * </ol>
 *
 * <p>这三层约束与 SOP prompt（第 1 层：软约束）和 Permission System（第 3 层：人工关口）
 * 共同构成"三层控制模型"。</p>
 */
@Slf4j
@Component
public class BomFlowGuardMiddleware implements MiddlewareBase {

    private final int maxSteps;

    /**
     * 工具调用的合法前置条件。
     * key = 工具方法名, value = 该工具调用前必须已调用过的工具集合。
     */
    static final Map<String, Set<String>> TOOL_PREREQUISITES = Map.of(
        "runDeterministicMatch", Set.of("parseBomFile"),
        "runAiEnhancement", Set.of("runDeterministicMatch"),
        "generateReviewWorkbook", Set.of("runDeterministicMatch")
    );

    /** 每个会话的已完成工具记录。 */
    private final ConcurrentHashMap<String, Set<String>> completedTools = new ConcurrentHashMap<>();

    /** 每个会话的推理轮次计数器。 */
    private final ConcurrentHashMap<String, AtomicInteger> stepCounters = new ConcurrentHashMap<>();

    public BomFlowGuardMiddleware(BomProperties bomProperties) {
        this.maxSteps = bomProperties.getAgentMaxSteps();
    }

    @Override
    public int order() {
        return 10;
    }

    /**
     * onAgent：整次运行的步数预算守卫。
     */
    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        String sessionId = resolveSessionId(ctx);
        AtomicInteger counter = stepCounters.computeIfAbsent(sessionId, k -> new AtomicInteger(0));

        int currentStep = counter.incrementAndGet();
        if (currentStep > maxSteps) {
            log.error("BOM flow guard: step budget exceeded for session {} (max={})", sessionId, maxSteps);
            return Flux.error(new IllegalStateException(
                "BOM 转换已达推理轮次上限（" + maxSteps + " 轮），强制终止。请检查任务状态。"));
        }

        log.debug("BOM flow guard: session {} step {}/{}", sessionId, currentStep, maxSteps);
        return next.apply(input);
    }

    /**
     * onActing：工具调用顺序硬校验。
     *
     * <p>在每次工具调用前检查前置条件是否满足。
     * 违反时返回错误事件给模型，让模型自行纠正（调用正确的前置工具）。</p>
     */
    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
                                     Function<ActingInput, Flux<AgentEvent>> next) {
        String sessionId = resolveSessionId(ctx);
        Set<String> completed = completedTools.computeIfAbsent(sessionId, k -> new LinkedHashSet<>());

        if (input.toolCalls() != null) {
            for (ToolUseBlock toolCall : input.toolCalls()) {
                String toolName = toolCall.getName();
                Set<String> prerequisites = TOOL_PREREQUISITES.get(toolName);
                if (prerequisites != null) {
                    for (String prereq : prerequisites) {
                        if (!completed.contains(prereq)) {
                            String errorMsg = String.format(
                                "顺序约束违反：调用 %s 前必须先完成 %s。请先调用 %s。",
                                toolName, prereq, prereq);
                            log.warn("BOM flow guard: {} (session={})", errorMsg, sessionId);
                            return Flux.error(new IllegalStateException(errorMsg));
                        }
                    }
                }
            }
        }

        // 包装 next 调用，工具成功后记录已完成
        return next.apply(input)
            .doOnComplete(() -> {
                if (input.toolCalls() != null) {
                    for (ToolUseBlock toolCall : input.toolCalls()) {
                        completed.add(toolCall.getName());
                        log.debug("BOM flow guard: tool completed: {} (session={})",
                            toolCall.getName(), sessionId);
                    }
                }
            });
    }

    /**
     * onSystemPrompt：每轮推理前注入动态业务上下文。
     */
    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String currentPrompt) {
        String sessionId = resolveSessionId(ctx);
        Set<String> completed = completedTools.getOrDefault(sessionId, Set.of());
        AtomicInteger counter = stepCounters.getOrDefault(sessionId, new AtomicInteger(0));

        String contextInjection = String.format("""

            ## 当前编排状态（由系统自动注入，每轮更新）
            - 推理轮次：%d / %d
            - 已完成工具：%s
            - 下一步：%s
            """,
            counter.get(), maxSteps,
            completed.isEmpty() ? "（无）" : String.join(" → ", completed),
            inferNextStep(completed));

        String base = currentPrompt == null ? "" : currentPrompt;
        return Mono.just(base + contextInjection);
    }

    /**
     * 清理会话状态（任务完成或取消后调用）。
     */
    public void clearSession(String sessionId) {
        completedTools.remove(sessionId);
        stepCounters.remove(sessionId);
    }

    /**
     * 获取某个会话已完成的工具列表（用于外部查询/审计）。
     */
    public Set<String> getCompletedTools(String sessionId) {
        return Set.copyOf(completedTools.getOrDefault(sessionId, Set.of()));
    }

    /**
     * 获取某个会话当前步数（供测试/监控使用）。
     */
    int getStepCount(String sessionId) {
        AtomicInteger counter = stepCounters.get(sessionId);
        return counter != null ? counter.get() : 0;
    }

    private String inferNextStep(Set<String> completed) {
        if (!completed.contains("parseBomFile")) {
            return "parseBomFile（解析文件与推断列映射）";
        }
        if (!completed.contains("runDeterministicMatch")) {
            return "runDeterministicMatch（执行确定性匹配）";
        }
        if (!completed.contains("runAiEnhancement")
                && !completed.contains("generateReviewWorkbook")) {
            return "runAiEnhancement（AI 增强，条件执行）或 generateReviewWorkbook";
        }
        if (!completed.contains("generateReviewWorkbook")) {
            return "generateReviewWorkbook（生成审核工作簿）";
        }
        return "（流程已完成）";
    }

    private String resolveSessionId(RuntimeContext ctx) {
        return ctx != null && ctx.getSessionId() != null
            ? ctx.getSessionId() : "unknown";
    }
}
