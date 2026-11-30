package com.richard.fyoung.bom.llm;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomLlmCallDO;
import com.richard.fyoung.bom.domain.enums.LlmNode;
import com.richard.fyoung.bom.mapper.BomLlmCallMapper;
import com.richard.fyoung.customerwork.core.model.ModelResponses;
import com.richard.fyoung.customerwork.infra.config.ChatModelFactory;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

/**
 * BOM Agent 的 LLM 模型网关。
 * <p>
 * 职责：
 * <ul>
 *   <li>惰性构建模型实例（与 ModelVisionOcrService 同一模式，配置缺失不阻止启动）</li>
 *   <li>包装请求/响应日志和用量记账（写 bom_llm_call 表）</li>
 *   <li>提供结构化调用接口供各 LlmNode（COLUMN_MAPPING / L4_PARAM 等）使用</li>
 * </ul>
 * </p>
 */
@Slf4j
@Component
public class BomModelGateway {

    private final BomProperties bomProperties;
    private final BomLlmCallMapper llmCallMapper;
    private volatile Model cachedModel;

    public BomModelGateway(BomProperties bomProperties, BomLlmCallMapper llmCallMapper) {
        this.bomProperties = bomProperties;
        this.llmCallMapper = llmCallMapper;
    }

    /**
     * 发送一次 LLM 请求并记账。
     *
     * @param node          调用节点标识
     * @param jobId         关联的 bom_job ID
     * @param tenantId      租户 ID
     * @param systemPrompt  系统提示词
     * @param userPrompt    用户提示词
     * @param promptVersion 提示词版本号
     * @return LLM 返回的原始文本
     */
    public String chat(LlmNode node, Long jobId, String tenantId,
                       String systemPrompt, String userPrompt, String promptVersion) {
        Model model = resolveModel();
        long startMs = System.currentTimeMillis();

        BomLlmCallDO callRecord = new BomLlmCallDO();
        callRecord.setTenantId(tenantId);
        callRecord.setJobId(jobId);
        callRecord.setNode(node.name());
        callRecord.setModel(model.getModelName());
        callRecord.setPromptVersion(promptVersion);
        callRecord.setAttempt(1);
        callRecord.setCreatedAt(LocalDateTime.now());

        try {
            Msg systemMsg = Msg.builder()
                .role(MsgRole.SYSTEM)
                .name("system")
                .content(TextBlock.builder().text(systemPrompt).build())
                .build();

            Msg userMsg = Msg.builder()
                .role(MsgRole.USER)
                .name("user")
                .content(TextBlock.builder().text(userPrompt).build())
                .build();

            int timeoutSeconds = bomProperties.getLlm().getTimeoutSeconds();
            List<ChatResponse> responses = model
                .stream(List.of(systemMsg, userMsg), List.of(), GenerateOptions.builder().build())
                .collectList()
                .block(Duration.ofSeconds(timeoutSeconds));

            if (responses == null || responses.isEmpty()) {
                throw new IllegalStateException("LLM returned empty response");
            }

            String text = ModelResponses.text(responses);
            long latencyMs = System.currentTimeMillis() - startMs;

            // 提取 token 用量（取最后一个非空 usage）
            int inputTokens = 0;
            int outputTokens = 0;
            for (int i = responses.size() - 1; i >= 0; i--) {
                ChatResponse resp = responses.get(i);
                if (resp != null && resp.getUsage() != null) {
                    inputTokens = resp.getUsage().getInputTokens();
                    outputTokens = resp.getUsage().getOutputTokens();
                    break;
                }
            }

            callRecord.setInputTokens(inputTokens);
            callRecord.setOutputTokens(outputTokens);
            callRecord.setLatencyMs((int) latencyMs);
            callRecord.setStatus("OK");
            callRecord.setResponseText(text != null && text.length() > 4000 ? text.substring(0, 4000) : text);
            llmCallMapper.insert(callRecord);

            log.info("BOM LLM call: node={}, jobId={}, model={}, in={}, out={}, latency={}ms",
                node, jobId, model.getModelName(), inputTokens, outputTokens, latencyMs);
            return text;

        } catch (Exception e) {
            long latencyMs = System.currentTimeMillis() - startMs;
            callRecord.setLatencyMs((int) latencyMs);
            callRecord.setStatus(e instanceof IllegalStateException ? "SCHEMA_ERROR" : "API_ERROR");
            callRecord.setResponseText(e.getMessage());
            try { llmCallMapper.insert(callRecord); } catch (Exception ex) {
                log.warn("Failed to save LLM call record", ex);
            }
            throw new RuntimeException("LLM call failed for node " + node + ": " + e.getMessage(), e);
        }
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
                        // OpenAI 优先读 OPENAI_API_KEY 环境变量
                        String envKey = System.getenv("OPENAI_API_KEY");
                        if (StringUtils.hasText(envKey)) {
                            apiKey = envKey.trim();
                        } else {
                            // 兜底尝试 DashScope key（兼容多厂商切换场景）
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
                    log.info("BOM LLM model built lazily: provider={}, model={}",
                        cfg.getProvider(), cfg.getName());
                }
            }
        }
        return m;
    }
}
