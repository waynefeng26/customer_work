package com.richard.fyoung.bom.agent;

import com.richard.fyoung.bom.agent.middleware.BomFlowGuardMiddleware;
import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.customerwork.infra.config.ChatModelFactory;
import com.richard.fyoung.customerwork.tool.ManagedToolkit;
import com.richard.fyoung.customerwork.tool.ToolkitConfigs;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * BOM 转换 HarnessAgent 工厂。
 *
 * <p>装配骨架对应重构方案 §5：</p>
 * <pre>
 *   ReActAgent orchestrator = ReActAgent.builder()
 *       .name("bom-conversion-orchestrator")
 *       .model(model)
 *       .sysPrompt(SOP_PROMPT)              // 原流程翻译成的作业规程
 *       .toolkit(bizToolkit)                // 复合工具
 *       .enableTaskList(true)               // 任务清单驱动，防跑偏
 *       .middleware(flowGuardMiddleware)     // 顺序校验 + 预算熔断
 *       .build();
 * </pre>
 *
 * <p>设计决策：</p>
 * <ul>
 *   <li><b>使用 ReActAgent 而非 HarnessAgent</b>：BOM 转换是批处理编排，
 *       不需要 Harness 的文件系统/沙箱/子 Agent 等长会话能力。
 *       ReActAgent + 粗粒度工具 + FlowGuard 中间件已足够。
 *       如后续需要子 Agent（如列映射专家），可升级为 HarnessAgent.fromAgent(inner)。</li>
 *   <li><b>工具串行执行</b>：BOM 步骤有严格顺序依赖，不启用并行工具调用。</li>
 *   <li><b>任务清单</b>：enableTaskList 让框架在每轮推理前注入进度提醒，
 *       长流程不跑偏。</li>
 * </ul>
 */
@Slf4j
@Component
public class BomConversionAgentFactory {

    private final BomProperties bomProperties;
    private final BomFlowGuardMiddleware flowGuardMiddleware;
    private final BomFileParsingTool fileParsingTool;
    private final BomMatchPipelineTool matchPipelineTool;
    private final BomAiEnhancementTool aiEnhancementTool;
    private final BomReviewGenerationTool reviewGenerationTool;

    private volatile Model cachedModel;

    public BomConversionAgentFactory(BomProperties bomProperties,
                                     BomFlowGuardMiddleware flowGuardMiddleware,
                                     BomFileParsingTool fileParsingTool,
                                     BomMatchPipelineTool matchPipelineTool,
                                     BomAiEnhancementTool aiEnhancementTool,
                                     BomReviewGenerationTool reviewGenerationTool) {
        this.bomProperties = bomProperties;
        this.flowGuardMiddleware = flowGuardMiddleware;
        this.fileParsingTool = fileParsingTool;
        this.matchPipelineTool = matchPipelineTool;
        this.aiEnhancementTool = aiEnhancementTool;
        this.reviewGenerationTool = reviewGenerationTool;
    }

    /**
     * 为一个 BOM 转换任务构建 Agent。
     *
     * <p>每个任务一个 Agent 实例（会话级），任务完成后释放。
     * Agent 按 SOP 自主编排工具调用顺序，FlowGuard 中间件保证顺序不可违反。</p>
     *
     * @param jobId   任务 ID，作为会话标识
     * @param jobUuid 任务 UUID，用于日志追踪
     * @return 已装配的 ReActAgent
     */
    public ReActAgent createAgent(Long jobId, String jobUuid) {
        Model model = resolveModel();

        // 构建工具集——4 个粗粒度复合工具，对应原 9 个 StepHandler
        // 使用 ManagedToolkit（串行执行）：BOM 步骤有严格顺序依赖，不启用并行工具调用
        ManagedToolkit toolkit = new ManagedToolkit(ToolkitConfigs.sequential());
        toolkit.registration().tool(fileParsingTool).apply();
        toolkit.registration().tool(matchPipelineTool).apply();
        toolkit.registration().tool(aiEnhancementTool).apply();
        toolkit.registration().tool(reviewGenerationTool).apply();

        ReActAgent agent = ReActAgent.builder()
            .name("bom-conversion-" + jobUuid)
            .model(model)
            .sysPrompt(BomSopPrompt.SOP)
            .toolkit(toolkit)
            .enableTaskList()
            .middleware(flowGuardMiddleware)
            .maxIters(bomProperties.getAgentMaxIterations())
            .build();

        log.info("BOM conversion agent created: jobId={}, jobUuid={}, model={}",
            jobId, jobUuid, model.getModelName());
        return agent;
    }

    /**
     * Agent 运行前，按任务持久化状态初始化 FlowGuard 会话。
     *
     * <p>release 会在每次运行结束时清空内存状态，而任务可能在用户确认点暂停后恢复，
     * 因此恢复时必须由数据库状态重建"已完成工具"，否则会被顺序校验误拦截。</p>
     */
    public void prepareSession(String sessionId, String jobStatus) {
        flowGuardMiddleware.initSession(sessionId, jobStatus);
    }

    /**
     * 任务完成后清理 Agent 关联的 FlowGuard 状态。
     */
    public void releaseAgent(String sessionId) {
        flowGuardMiddleware.clearSession(sessionId);
    }

    private Model resolveModel() {
        Model m = cachedModel;
        if (m == null) {
            synchronized (this) {
                m = cachedModel;
                if (m == null) {
                    BomProperties.Llm cfg = bomProperties.getLlm();
                    String apiKey = cfg.getApiKey();
                    if (!StringUtils.hasText(apiKey)) {
                        String envKey = System.getenv("OPENAI_API_KEY");
                        if (StringUtils.hasText(envKey)) {
                            apiKey = envKey.trim();
                        } else {
                            apiKey = ChatModelFactory.resolveDashScopeKey(null);
                        }
                    }
                    GenerateOptions options = GenerateOptions.builder()
                        .temperature(cfg.getTemperature())
                        .maxTokens(cfg.getMaxTokens())
                        .build();
                    m = ChatModelFactory.build(
                        cfg.getProvider(), cfg.getName(), apiKey, cfg.getBaseUrl(),
                        false, options, null, null);
                    cachedModel = m;
                    log.info("BOM agent model built: provider={}, model={}",
                        cfg.getProvider(), cfg.getName());
                }
            }
        }
        return m;
    }
}
