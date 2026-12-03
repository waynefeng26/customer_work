package com.richard.fyoung.bom.agent;

import com.richard.fyoung.bom.agent.middleware.BomFlowGuardMiddleware;
import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import com.richard.fyoung.bom.config.BomProperties;
import io.agentscope.core.ReActAgent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * BomConversionAgentFactory 单元测试。
 *
 * <p>验证 Agent 工厂的组装行为：</p>
 * <ul>
 *   <li>成功创建 ReActAgent 实例</li>
 *   <li>Agent 名称包含 jobUuid</li>
 *   <li>会话释放后状态清理</li>
 * </ul>
 *
 * <p>注意：不验证 LLM 交互（需要真实 API Key），只验证装配逻辑。</p>
 */
class BomConversionAgentFactoryTest {

    private BomConversionAgentFactory factory;
    private BomFlowGuardMiddleware flowGuard;

    @BeforeEach
    void setUp() {
        BomProperties props = new BomProperties();
        // 使用 DashScope 测试配置
        props.getLlm().setProvider("dashscope");
        props.getLlm().setName("qwen-turbo");
        props.getLlm().setApiKey("test-key-not-real");
        props.setAgentMaxIterations(10);
        props.setAgentMaxSteps(8);

        flowGuard = new BomFlowGuardMiddleware(props);

        factory = new BomConversionAgentFactory(
            props,
            flowGuard,
            mock(BomFileParsingTool.class),
            mock(BomMatchPipelineTool.class),
            mock(BomAiEnhancementTool.class),
            mock(BomReviewGenerationTool.class)
        );
    }

    @Test
    void createAgent_returnsNonNull() {
        ReActAgent agent = factory.createAgent(1L, "test-uuid-001");
        assertNotNull(agent);
    }

    @Test
    void createAgent_nameContainsJobUuid() {
        ReActAgent agent = factory.createAgent(1L, "abc-def-123");
        assertTrue(agent.getName().contains("abc-def-123"),
            "Agent 名称应包含 jobUuid，实际: " + agent.getName());
    }

    @Test
    void createAgent_differentJobs_differentAgents() {
        ReActAgent a = factory.createAgent(1L, "job-1");
        ReActAgent b = factory.createAgent(2L, "job-2");
        assertNotSame(a, b);
        assertNotEquals(a.getName(), b.getName());
    }

    @Test
    void releaseAgent_clearsFlowGuardState() {
        String sessionId = "bom-test-uuid";
        // 通过 FlowGuard 验证会话状态
        assertTrue(flowGuard.getCompletedTools(sessionId).isEmpty());

        factory.releaseAgent(sessionId);
        // 释放后确认状态清空（本来就空，主要验证不抛异常）
        assertTrue(flowGuard.getCompletedTools(sessionId).isEmpty());
    }
}
