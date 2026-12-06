package com.richard.fyoung.bom.mcp;

import com.richard.fyoung.bom.agent.BomToolNames;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.WebMvcStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 MCP Server 在 test profile 下装配正常，且注册了预期工具。
 */
@SpringBootTest
@ActiveProfiles("test")
class BomMcpServerConfigTest {

    @Autowired
    ApplicationContext ctx;

    @Test
    void mcpBeans_areWired() {
        assertNotNull(ctx.getBean(BomMcpProperties.class), "MCP 配置属性应存在");
        assertNotNull(ctx.getBean(WebMvcStreamableServerTransportProvider.class), "MCP 传输层应装配");
        assertNotNull(ctx.getBean(McpSyncServer.class), "MCP 同步服务器应装配");
        assertNotNull(ctx.getBean("bomMcpRouter", RouterFunction.class), "MCP 路由应注册");
    }

    @Test
    void mcpProperties_haveDefaults() {
        BomMcpProperties props = ctx.getBean(BomMcpProperties.class);
        assertNotNull(props.getEndpoint());
        assertTrue(props.isEnabled());
    }

    @Test
    void mcpServer_has4BomTools() {
        McpSyncServer server = ctx.getBean(McpSyncServer.class);
        List<McpSchema.Tool> tools = server.listTools();
        assertNotNull(tools);

        Set<String> toolNames = tools.stream()
            .map(McpSchema.Tool::name)
            .collect(Collectors.toSet());

        assertEquals(7, toolNames.size(), "应注册 7 个 BOM 工具（4 核心 + 3 辅助）");
        assertTrue(toolNames.contains(BomToolNames.PARSE_BOM_FILE));
        assertTrue(toolNames.contains(BomToolNames.RUN_DETERMINISTIC_MATCH));
        assertTrue(toolNames.contains(BomToolNames.RUN_AI_ENHANCEMENT));
        assertTrue(toolNames.contains(BomToolNames.GENERATE_REVIEW_WORKBOOK));
        assertTrue(toolNames.contains(BomToolNames.CREATE_BOM_JOB));
        assertTrue(toolNames.contains(BomToolNames.GET_JOB_STATUS));
        assertTrue(toolNames.contains(BomToolNames.GET_JOB_RESULTS_SUMMARY));
    }
}
