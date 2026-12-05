package com.richard.fyoung.bom.agent.middleware;

import com.richard.fyoung.bom.agent.BomToolNames;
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

import static com.richard.fyoung.bom.agent.BomToolNames.GENERATE_REVIEW_WORKBOOK;
import static com.richard.fyoung.bom.agent.BomToolNames.PARSE_BOM_FILE;
import static com.richard.fyoung.bom.agent.BomToolNames.RUN_AI_ENHANCEMENT;
import static com.richard.fyoung.bom.agent.BomToolNames.RUN_DETERMINISTIC_MATCH;

/**
 * BOM 流程守卫中间件（Harness 控制面第 2 层：代码强制）。
 *
 * <p>利用 {@link MiddlewareBase} 的 hook 位实现三类硬约束，不可被 LLM 绕过：</p>
 * <ol>
 *   <li><b>顺序硬校验（onActing）</b>：确保工具按 SOP 顺序调用。
     *       例如"未调用 parse_bom_file 前，拒绝执行 run_deterministic_match"。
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
     * key = 工具名（{@code @Tool(name)}，见 {@link BomToolNames}）,
     * value = 该工具调用前必须已调用过的工具集合。
     */
    static final Map<String, Set<String>> TOOL_PREREQUISITES = Map.of(
        RUN_DETERMINISTIC_MATCH, Set.of(PARSE_BOM_FILE),
        RUN_AI_ENHANCEMENT, Set.of(RUN_DETERMINISTIC_MATCH),
        GENERATE_REVIEW_WORKBOOK, Set.of(RUN_DETERMINISTIC_MATCH)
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
     * 根据任务在数据库中的持久化状态，推导"此前已完成的工具"。
     *
     * <p>FlowGuard 的内存状态在每次 {@code execute()} 结束时都会被清理，而任务可能在
     * MAPPING_PENDING 等状态暂停、由用户操作后再次恢复。恢复时必须以数据库状态为准
     * 重建前置条件，否则从步骤 2 开始的恢复会因 parse_bom_file 记录丢失而被顺序校验拦截。</p>
     *
     * <ul>
     *   <li>MAPPING_PENDING：parse_bom_file 已完成（该状态由其写入）</li>
     *   <li>MATCHING_DET：parse_bom_file 已完成；匹配可能仍在进行，run_deterministic_match
     *       不视为完成（该工具按 extJobId 幂等，恢复时需再次调用以轮询并拉取结果）</li>
     *   <li>REVIEW_READY / REVIEW_PROCESSING：前三步均已完成</li>
     *   <li>其余状态（CREATED/PARSING/FAILED 等）：从头开始，无已完成工具</li>
     * </ul>
     */
    static Set<String> completedToolsForStatus(String jobStatus) {
        if (jobStatus == null) {
            return Set.of();
        }
        switch (jobStatus) {
            case "MAPPING_PENDING":
            case "MATCHING_DET":
                return Set.of(PARSE_BOM_FILE);
            case "REVIEW_READY":
            case "REVIEW_PROCESSING":
                return Set.of(PARSE_BOM_FILE, RUN_DETERMINISTIC_MATCH);
            default:
                return Set.of();
        }
    }

    /**
     * 以任务持久化状态初始化会话：重置计数器，并预置已完成工具。
     * 须在每次 agent 运行前调用（先于 {@code agent.call()}）。
     */
    public void initSession(String sessionId, String jobStatus) {
        clearSession(sessionId);
        Set<String> seeded = new LinkedHashSet<>(completedToolsForStatus(jobStatus));
        completedTools.put(sessionId, seeded);
        log.info("BOM flow guard: session {} initialized from status {}, completed={}",
            sessionId, jobStatus, seeded);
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
        if (!completed.contains(PARSE_BOM_FILE)) {
            return PARSE_BOM_FILE + "（解析文件与推断列映射）";
        }
        if (!completed.contains(RUN_DETERMINISTIC_MATCH)) {
            return RUN_DETERMINISTIC_MATCH + "（执行确定性匹配）";
        }
        if (!completed.contains(RUN_AI_ENHANCEMENT)
                && !completed.contains(GENERATE_REVIEW_WORKBOOK)) {
            return RUN_AI_ENHANCEMENT + "（AI 增强，条件执行）或 " + GENERATE_REVIEW_WORKBOOK;
        }
        if (!completed.contains(GENERATE_REVIEW_WORKBOOK)) {
            return GENERATE_REVIEW_WORKBOOK + "（生成审核工作簿）";
        }
        return "（流程已完成）";
    }

    private String resolveSessionId(RuntimeContext ctx) {
        return ctx != null && ctx.getSessionId() != null
            ? ctx.getSessionId() : "unknown";
    }
}
