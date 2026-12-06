package com.richard.fyoung.bom.mcp;

import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomJobCreationTool;
import com.richard.fyoung.bom.agent.tools.BomJobResultsSummaryTool;
import com.richard.fyoung.bom.agent.tools.BomJobStatusTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.WebMvcStreamableServerTransportProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;

/**
 * BOM MCP Server 装配。
 *
 * <p>参考 admin-server 的 {@code GitToolsConfiguration}，同技术栈同模式。
 * 工具在后续 Task 中逐步注册。</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "bom.mcp", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(BomMcpProperties.class)
public class BomMcpServerConfig {

    private static final Logger log = LoggerFactory.getLogger(BomMcpServerConfig.class);
    private static final String SERVER_NAME = "bom-mcp-server";
    private static final String SERVER_VERSION = "1.0.0";

    @Bean
    public WebMvcStreamableServerTransportProvider bomMcpTransport(BomMcpProperties properties) {
        log.info("[bom-mcp] endpoint enabled, path={}", properties.getEndpoint());
        return WebMvcStreamableServerTransportProvider.builder()
            .mcpEndpoint(properties.getEndpoint())
            .build();
    }

    @Bean(destroyMethod = "close")
    public McpSyncServer bomMcpServer(WebMvcStreamableServerTransportProvider bomMcpTransport,
                                      BomFileParsingTool fileParsingTool,
                                      BomMatchPipelineTool matchPipelineTool,
                                      BomAiEnhancementTool aiEnhancementTool,
                                      BomReviewGenerationTool reviewGenerationTool,
                                      BomJobCreationTool jobCreationTool,
                                      BomJobStatusTool jobStatusTool,
                                      BomJobResultsSummaryTool jobResultsSummaryTool) {
        List<McpServerFeatures.SyncToolSpecification> tools = BomToolDefinitions.all(
            fileParsingTool, matchPipelineTool, aiEnhancementTool, reviewGenerationTool,
            jobCreationTool, jobStatusTool, jobResultsSummaryTool);
        log.info("[bom-mcp] registering {} tools", tools.size());
        return McpServer.sync(bomMcpTransport)
            .serverInfo(SERVER_NAME, SERVER_VERSION)
            .instructions("BOM 转换工具集：文件解析、确定性匹配、AI 增强、审核工作簿生成。")
            .tools(tools)
            .build();
    }

    @Bean
    public RouterFunction<ServerResponse> bomMcpRouter(WebMvcStreamableServerTransportProvider bomMcpTransport) {
        return bomMcpTransport.getRouterFunction();
    }
}
