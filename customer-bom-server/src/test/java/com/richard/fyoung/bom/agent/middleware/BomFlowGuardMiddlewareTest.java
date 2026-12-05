package com.richard.fyoung.bom.agent.middleware;

import com.richard.fyoung.bom.config.BomProperties;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static com.richard.fyoung.bom.agent.BomToolNames.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * FlowGuard 中间件单元测试。
 *
 * <p>验证三层硬约束：顺序校验、步数熔断、动态上下文注入。</p>
 */
class BomFlowGuardMiddlewareTest {

    private BomFlowGuardMiddleware middleware;
    private static final String SESSION_ID = "bom-test-session";

    @BeforeEach
    void setUp() {
        BomProperties props = new BomProperties();
        props.setAgentMaxSteps(5);
        middleware = new BomFlowGuardMiddleware(props);
    }

    private RuntimeContext ctx(String sessionId) {
        return RuntimeContext.builder().sessionId(sessionId).build();
    }

    private AgentInput userInput() {
        return new AgentInput(List.of(
            Msg.builder().role(MsgRole.USER)
                .content(TextBlock.builder().text("test").build())
                .build()));
    }

    private ActingInput actingInput(String toolName) {
        return new ActingInput(List.of(
            new ToolUseBlock("tc-1", toolName, Map.of("jobId", 1), null)));
    }

    private static final List<AgentEvent> AGENT_EVENTS = List.of(
        new AgentResultEvent(Msg.builder().role(MsgRole.ASSISTANT)
            .content(TextBlock.builder().text("done").build()).build()));

    @Nested
    class ToolOrderValidation {

        @ParameterizedTest(name = "调用 {0} 前必须完成 {1}")
        @CsvSource({
            "run_deterministic_match, parse_bom_file",
            "run_ai_enhancement, run_deterministic_match",
            "generate_review_workbook, run_deterministic_match"
        })
        void prerequisite_notMet_shouldReject(String toolName, String requiredPre) {
            StepVerifier.create(middleware.onActing(
                    null, ctx(SESSION_ID), actingInput(toolName),
                    in -> Flux.fromIterable(AGENT_EVENTS)))
                .expectErrorMatches(e -> e instanceof IllegalStateException
                    && e.getMessage().contains("顺序约束违反")
                    && e.getMessage().contains(requiredPre))
                .verify();
        }

        @Test
        void parseBomFile_alwaysAllowed() {
            AtomicInteger calls = new AtomicInteger();
            StepVerifier.create(middleware.onActing(
                    null, ctx(SESSION_ID), actingInput(PARSE_BOM_FILE),
                    in -> { calls.incrementAndGet(); return Flux.fromIterable(AGENT_EVENTS); }))
                .expectNextSequence(AGENT_EVENTS)
                .expectComplete()
                .verify();
            assertEquals(1, calls.get());
        }

        @Test
        void runDeterministicMatch_afterParseBomFile_shouldPass() {
            // 完成 parseBomFile
            middleware.onActing(null, ctx(SESSION_ID), actingInput(PARSE_BOM_FILE),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();

            // 然后 runDeterministicMatch 应该通过
            AtomicInteger calls = new AtomicInteger();
            StepVerifier.create(middleware.onActing(
                    null, ctx(SESSION_ID), actingInput(RUN_DETERMINISTIC_MATCH),
                    in -> { calls.incrementAndGet(); return Flux.fromIterable(AGENT_EVENTS); }))
                .expectNextSequence(AGENT_EVENTS)
                .expectComplete()
                .verify();
            assertEquals(1, calls.get());
        }

        @Test
        void fullSequence_allToolsInOrder_shouldPass() {
            String[] tools = {PARSE_BOM_FILE, RUN_DETERMINISTIC_MATCH, RUN_AI_ENHANCEMENT, GENERATE_REVIEW_WORKBOOK};

            for (String tool : tools) {
                middleware.onActing(null, ctx(SESSION_ID), actingInput(tool),
                    in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            }

            Set<String> completed = middleware.getCompletedTools(SESSION_ID);
            assertEquals(4, completed.size());
            assertTrue(completed.containsAll(Set.of(tools)));
        }

        @Test
        void aiEnhancement_skipped_reviewStillAllowed() {
            // AI 增强是可选的：parse → match → 跳过 AI → review
            middleware.onActing(null, ctx(SESSION_ID), actingInput(PARSE_BOM_FILE),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            middleware.onActing(null, ctx(SESSION_ID), actingInput(RUN_DETERMINISTIC_MATCH),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();

            AtomicInteger calls = new AtomicInteger();
            StepVerifier.create(middleware.onActing(
                    null, ctx(SESSION_ID), actingInput(GENERATE_REVIEW_WORKBOOK),
                    in -> { calls.incrementAndGet(); return Flux.fromIterable(AGENT_EVENTS); }))
                .expectNextSequence(AGENT_EVENTS)
                .expectComplete()
                .verify();
            assertEquals(1, calls.get());
        }
    }

    @Nested
    class StepBudgetEnforcement {

        @Test
        void withinBudget_shouldPass() {
            for (int i = 0; i < 5; i++) {
                AtomicInteger calls = new AtomicInteger();
                StepVerifier.create(middleware.onAgent(
                        null, ctx(SESSION_ID), userInput(),
                        in -> { calls.incrementAndGet(); return Flux.fromIterable(AGENT_EVENTS); }))
                    .expectNextSequence(AGENT_EVENTS)
                    .expectComplete()
                    .verify();
                assertEquals(1, calls.get());
            }
        }

        @Test
        void exceedBudget_shouldReject() {
            // 用完 5 步预算
            for (int i = 0; i < 5; i++) {
                middleware.onAgent(null, ctx(SESSION_ID), userInput(),
                    in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            }

            // 第 6 步应被拒绝
            StepVerifier.create(middleware.onAgent(
                    null, ctx(SESSION_ID), userInput(),
                    in -> Flux.fromIterable(AGENT_EVENTS)))
                .expectErrorMatches(e -> e instanceof IllegalStateException
                    && e.getMessage().contains("推理轮次上限"))
                .verify();
        }

        @Test
        void differentSessions_independentBudgets() {
            // 会话 A 用完预算
            for (int i = 0; i < 5; i++) {
                middleware.onAgent(null, ctx("session-a"), userInput(),
                    in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            }

            // 会话 B 仍有预算
            AtomicInteger calls = new AtomicInteger();
            StepVerifier.create(middleware.onAgent(
                    null, ctx("session-b"), userInput(),
                    in -> { calls.incrementAndGet(); return Flux.fromIterable(AGENT_EVENTS); }))
                .expectNextSequence(AGENT_EVENTS)
                .expectComplete()
                .verify();
            assertEquals(1, calls.get());
        }
    }

    @Nested
    class SessionCleanup {

        @Test
        void clearSession_resetsState() {
            // 完成工具 + 消耗步数
            middleware.onActing(null, ctx(SESSION_ID), actingInput(PARSE_BOM_FILE),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            middleware.onAgent(null, ctx(SESSION_ID), userInput(),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();

            assertFalse(middleware.getCompletedTools(SESSION_ID).isEmpty());
            assertTrue(middleware.getStepCount(SESSION_ID) > 0);

            // 清理
            middleware.clearSession(SESSION_ID);

            // 状态已重置
            assertTrue(middleware.getCompletedTools(SESSION_ID).isEmpty());
            assertEquals(0, middleware.getStepCount(SESSION_ID));
        }
    }

    @Nested
    class ResumeAfterPause {

        @Test
        void resumeFromMappingPending_afterClear_runDeterministicMatchAllowed() {
            // 第一次运行：解析后暂停，finally 清理会话
            middleware.onActing(null, ctx(SESSION_ID), actingInput(PARSE_BOM_FILE),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            middleware.clearSession(SESSION_ID);

            // 恢复运行：由 DB 状态重建已完成工具
            middleware.initSession(SESSION_ID, "MAPPING_PENDING");

            AtomicInteger calls = new AtomicInteger();
            StepVerifier.create(middleware.onActing(
                    null, ctx(SESSION_ID), actingInput(RUN_DETERMINISTIC_MATCH),
                    in -> { calls.incrementAndGet(); return Flux.fromIterable(AGENT_EVENTS); }))
                .expectNextSequence(AGENT_EVENTS)
                .expectComplete()
                .verify();
            assertEquals(1, calls.get());
        }

        @Test
        void withoutInit_afterClear_resumeIsRejected() {
            // 回归：未重建状态时，恢复执行会被误拦截（本次修复要避免的问题）
            middleware.clearSession(SESSION_ID);
            StepVerifier.create(middleware.onActing(
                    null, ctx(SESSION_ID), actingInput(RUN_DETERMINISTIC_MATCH),
                    in -> Flux.fromIterable(AGENT_EVENTS)))
                .expectErrorMatches(e -> e.getMessage().contains("顺序约束违反"))
                .verify();
        }

        @Test
        void initSession_resetsStepBudget() {
            for (int i = 0; i < 5; i++) {
                middleware.onAgent(null, ctx(SESSION_ID), userInput(),
                    in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();
            }
            middleware.initSession(SESSION_ID, "MAPPING_PENDING");
            assertEquals(0, middleware.getStepCount(SESSION_ID));
        }

        @Test
        void completedToolsForStatus_mapping() {
            assertEquals(Set.of(), BomFlowGuardMiddleware.completedToolsForStatus("CREATED"));
            assertEquals(Set.of(), BomFlowGuardMiddleware.completedToolsForStatus(null));
            assertEquals(Set.of(PARSE_BOM_FILE),
                BomFlowGuardMiddleware.completedToolsForStatus("MAPPING_PENDING"));
            // MATCHING_DET：匹配可能未完成，必须允许再次调用 runDeterministicMatch
            assertEquals(Set.of(PARSE_BOM_FILE),
                BomFlowGuardMiddleware.completedToolsForStatus("MATCHING_DET"));
            assertEquals(Set.of(PARSE_BOM_FILE, RUN_DETERMINISTIC_MATCH),
                BomFlowGuardMiddleware.completedToolsForStatus("REVIEW_READY"));
        }
    }

    @Nested
    class DynamicContextInjection {

        @Test
        void onSystemPrompt_injectsContext() {
            middleware.onActing(null, ctx(SESSION_ID), actingInput(PARSE_BOM_FILE),
                in -> Flux.fromIterable(AGENT_EVENTS)).blockLast();

            StepVerifier.create(middleware.onSystemPrompt(null, ctx(SESSION_ID), "BASE PROMPT"))
                .assertNext(prompt -> {
                    assertTrue(prompt.contains("BASE PROMPT"));
                    assertTrue(prompt.contains("当前编排状态"));
                    assertTrue(prompt.contains(PARSE_BOM_FILE));
                    assertTrue(prompt.contains(RUN_DETERMINISTIC_MATCH));
                })
                .expectComplete()
                .verify();
        }

        @Test
        void onSystemPrompt_nullPrompt_doesNotThrow() {
            StepVerifier.create(middleware.onSystemPrompt(null, ctx(SESSION_ID), null))
                .assertNext(prompt -> {
                    assertNotNull(prompt);
                    assertTrue(prompt.contains("当前编排状态"));
                })
                .expectComplete()
                .verify();
        }
    }

    @Nested
    class PrerequisiteMapCompleteness {

        @Test
        void allPrerequisites_referenceExistingTools() {
            Set<String> allTools = Set.of(
                PARSE_BOM_FILE, RUN_DETERMINISTIC_MATCH, RUN_AI_ENHANCEMENT, GENERATE_REVIEW_WORKBOOK);

            for (var entry : BomFlowGuardMiddleware.TOOL_PREREQUISITES.entrySet()) {
                assertTrue(allTools.contains(entry.getKey()),
                    "TOOL_PREREQUISITES key " + entry.getKey() + " 不在工具集中");
                for (String prereq : entry.getValue()) {
                    assertTrue(allTools.contains(prereq),
                        "前置条件 " + prereq + " 不在工具集中");
                }
            }
        }

        @Test
        void parseBomFile_hasNoPrerequisites() {
            assertNull(BomFlowGuardMiddleware.TOOL_PREREQUISITES.get(PARSE_BOM_FILE),
                "parseBomFile 是第一个工具，不应有前置条件");
        }
    }
}
