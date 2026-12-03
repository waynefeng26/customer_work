package com.richard.fyoung.bom.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BomProperties Agent 配置扩展测试。
 *
 * <p>验证新增 Agent 配置字段的默认值合理，防止遗漏初始化导致的 NPE 或 0 值。</p>
 */
class BomPropertiesAgentConfigTest {

    @Test
    void agentEnabled_defaultTrue() {
        BomProperties props = new BomProperties();
        assertTrue(props.isAgentEnabled(),
            "Agent 编排默认应启用（新架构是默认路径）");
    }

    @Test
    void agentMaxIterations_reasonableDefault() {
        BomProperties props = new BomProperties();
        assertTrue(props.getAgentMaxIterations() >= 10,
            "maxIterations 至少 10（4 个工具 + 决策轮次 + 余量）");
        assertTrue(props.getAgentMaxIterations() <= 50,
            "maxIterations 不应过大（防止无限循环烧 token）");
    }

    @Test
    void agentMaxSteps_greaterThanToolCount() {
        BomProperties props = new BomProperties();
        assertTrue(props.getAgentMaxSteps() > 4,
            "maxSteps 应大于工具数 4（至少需要 4 轮工具调用 + 决策轮次）");
    }

    @Test
    void agentMaxSteps_lessThanMaxIterations() {
        BomProperties props = new BomProperties();
        assertTrue(props.getAgentMaxSteps() <= props.getAgentMaxIterations(),
            "maxSteps（FlowGuard 预算）不应大于 maxIterations（框架上限）");
    }

    @Test
    void threadPool_reasonableDefaults() {
        BomProperties props = new BomProperties();
        assertTrue(props.getAgentPoolCoreSize() >= 1, "核心线程至少 1");
        assertTrue(props.getAgentPoolMaxSize() >= props.getAgentPoolCoreSize(),
            "最大线程应 >= 核心线程");
        assertTrue(props.getAgentPoolQueueCapacity() > 0, "队列容量应为正数");
        assertTrue(props.getAgentPoolAwaitTerminationSeconds() > 0, "优雅关闭等待应为正数");
    }

    @Test
    void workerPollIntervalMs_deprecated_stillHasDefault() {
        BomProperties props = new BomProperties();
        assertTrue(props.getWorkerPollIntervalMs() > 0,
            "已弃用字段仍保留默认值以兼容 agentEnabled=false 回退场景");
    }
}
