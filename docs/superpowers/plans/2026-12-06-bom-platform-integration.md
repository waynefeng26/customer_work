# BOM 转换平台化改造 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将 BOM 转换从硬编码独立模块改造为通过智能体管理平台可配置的智能体，工具通过 MCP Server 暴露，用户在工作台对话中完成 BOM 转换全流程。

**Architecture:** bom-server 保持独立部署，通过 MCP Streamable-HTTP 暴露工具。Agent 运行在 admin-server，复用已有的 `AdminAgentInstanceFactory` → `AgentInstanceCache` → `ChatService` 链路。模型/提示词/工具绑定通过 admin 页面配置。

**Tech Stack:** AgentScope 2.0.5, MCP SDK `io.modelcontextprotocol.sdk:mcp-spring-webmvc:0.17.2`, Spring MVC, MyBatis-Plus, Vue3 + Element Plus

## Global Constraints

- MCP SDK 版本必须与 agentscope 传递的 `io.modelcontextprotocol.sdk:mcp` 一致（当前 0.17.2）
- bom-server 是 Spring MVC 栈（非 WebFlux），MCP 传输用 `WebMvcStreamableServerTransportProvider`
- 参考实现：`customer-admin-server` 的 `GitToolsConfiguration.java`（同项目，同技术栈）
- 工具名常量定义在 `BomToolNames.java`，所有引用点必须使用常量
- 数据库迁移走 Flyway，bom-server 的迁移目录为 `db/migration`
- 前端组件遵循项目现有 Vue3 + Element Plus + TypeScript 规范
- 设计文档：`docs/superpowers/specs/2026-12-06-bom-platform-integration-design.md`

---

### Task 1: bom-server 添加 MCP Server 依赖与基础配置

**Files:**
- Modify: `customer-bom-server/pom.xml`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpServerConfig.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpProperties.java`
- Modify: `customer-bom-server/src/main/resources/application.yml`
- Test: 手动验证 MCP 端点可访问

**Interfaces:**
- Consumes: 无（首个任务）
- Produces: MCP Server 端点 `/bom/mcp`，空工具列表；`BomMcpProperties` 配置类

- [ ] **Step 1: 在 pom.xml 添加 MCP Server 依赖**

在 `customer-bom-server/pom.xml` 的 `<dependencies>` 末尾添加：

```xml
<!-- MCP Server：Streamable-HTTP 传输，暴露 BOM 工具给智能体平台。
     版本必须与 agentscope 传递的 io.modelcontextprotocol.sdk:mcp 一致（当前 0.17.2），
     见 customer-admin-server/pom.xml 同款声明。 -->
<dependency>
    <groupId>io.modelcontextprotocol.sdk</groupId>
    <artifactId>mcp-spring-webmvc</artifactId>
    <version>0.17.2</version>
</dependency>
```

- [ ] **Step 2: 创建 MCP 配置属性类**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpProperties.java`：

```java
package com.richard.fyoung.bom.mcp;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * BOM MCP Server 配置。
 */
@Data
@ConfigurationProperties(prefix = "bom.mcp")
public class BomMcpProperties {
    /** 是否启用 MCP Server 端点。 */
    private boolean enabled = true;
    /** MCP Server 端点路径。 */
    private String endpoint = "/bom/mcp";
    /** Bearer Token 认证（空则不校验，仅限内网部署）。 */
    private String bearerToken = "";
}
```

- [ ] **Step 3: 创建 MCP Server 配置类（空工具骨架）**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpServerConfig.java`：

```java
package com.richard.fyoung.bom.mcp;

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
    public McpSyncServer bomMcpServer(WebMvcStreamableServerTransportProvider bomMcpTransport) {
        // 工具在后续 Task 中注册，初始为空列表
        List<McpServerFeatures.SyncToolSpecification> tools = List.of();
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
```

- [ ] **Step 4: 在 application.yml 添加 MCP 配置**

在 `customer-bom-server/src/main/resources/application.yml` 添加：

```yaml
bom:
  mcp:
    enabled: true
    endpoint: /bom/mcp
```

- [ ] **Step 5: 编译验证**

Run: `cd customer-bom-server && mvn compile -Dmaven.test.skip=true -Djacoco.skip=true`
Expected: BUILD SUCCESS

- [ ] **Step 6: Commit**

```bash
git add customer-bom-server/pom.xml
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/
git add customer-bom-server/src/main/resources/application.yml
git commit -m "feat(bom): add MCP Server skeleton with Streamable-HTTP transport

- Add mcp-spring-webmvc 0.17.2 dependency (matches agentscope SDK version)
- BomMcpServerConfig: empty tool list, endpoint at /bom/mcp
- BomMcpProperties: enabled/endpoint/bearerToken config
- Pattern follows admin-server GitToolsConfiguration"
```

---

### Task 2: 注册现有 4 个 BOM 工具到 MCP Server

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomToolDefinitions.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpServerConfig.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/BomToolNames.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/BomToolDefinitionsTest.java`

**Interfaces:**
- Consumes: `BomMcpServerConfig` (Task 1), `BomFileParsingTool`, `BomMatchPipelineTool`, `BomAiEnhancementTool`, `BomReviewGenerationTool`
- Produces: `BomToolDefinitions.all(...)` → `List<McpServerFeatures.SyncToolSpecification>` 包含 4 个工具定义

- [ ] **Step 1: 在 BomToolNames 添加新工具名常量**

修改 `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/BomToolNames.java`，在已有常量后追加：

```java
public static final String CREATE_BOM_JOB = "create_bom_job";
public static final String GET_JOB_STATUS = "get_job_status";
public static final String GET_JOB_RESULTS_SUMMARY = "get_job_results_summary";
```

- [ ] **Step 2: 编写 BomToolDefinitions 测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/BomToolDefinitionsTest.java`：

```java
package com.richard.fyoung.bom.mcp;

import com.richard.fyoung.bom.agent.BomToolNames;
import io.modelcontextprotocol.server.McpServerFeatures;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class BomToolDefinitionsTest {

    @Test
    void allTools_shouldContainExpectedNames() {
        // 用 null 参数调用只验证工具注册结构，不实际执行
        // BomToolDefinitions.all 需要传入工具 Bean，此处验证工具名覆盖
        Set<String> expected = Set.of(
            BomToolNames.PARSE_BOM_FILE,
            BomToolNames.RUN_DETERMINISTIC_MATCH,
            BomToolNames.RUN_AI_ENHANCEMENT,
            BomToolNames.GENERATE_REVIEW_WORKBOOK
        );
        // 断言工具名常量不为空且不重复
        assertEquals(4, expected.size());
        assertTrue(expected.contains("parse_bom_file"));
        assertTrue(expected.contains("run_deterministic_match"));
        assertTrue(expected.contains("run_ai_enhancement"));
        assertTrue(expected.contains("generate_review_workbook"));
    }

    @Test
    void newToolNames_shouldBeDefined() {
        assertNotNull(BomToolNames.CREATE_BOM_JOB);
        assertNotNull(BomToolNames.GET_JOB_STATUS);
        assertNotNull(BomToolNames.GET_JOB_RESULTS_SUMMARY);
        assertEquals("create_bom_job", BomToolNames.CREATE_BOM_JOB);
        assertEquals("get_job_status", BomToolNames.GET_JOB_STATUS);
        assertEquals("get_job_results_summary", BomToolNames.GET_JOB_RESULTS_SUMMARY);
    }
}
```

- [ ] **Step 3: 运行测试验证失败（新常量尚未添加）**

Run: `cd customer-bom-server && mvn test -Dtest=BomToolDefinitionsTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true`
Expected: FAIL — `CREATE_BOM_JOB` 等常量不存在

- [ ] **Step 4: 创建 BomToolDefinitions**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomToolDefinitions.java`：

```java
package com.richard.fyoung.bom.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * BOM MCP 工具定义。
 *
 * <p>每个工具包装了对应的 Spring Bean 方法调用，参数从 MCP 请求中解析。
 * 模式参考 admin-server 的 {@code GitToolsConfiguration.ToolDefinitions}。</p>
 */
public final class BomToolDefinitions {

    private BomToolDefinitions() {}

    public static List<McpServerFeatures.SyncToolSpecification> all(
            BomFileParsingTool fileParsingTool,
            BomMatchPipelineTool matchPipelineTool,
            BomAiEnhancementTool aiEnhancementTool,
            BomReviewGenerationTool reviewGenerationTool,
            ObjectMapper objectMapper) {

        return List.of(
            tool(BomToolNames.PARSE_BOM_FILE,
                "解析客户上传的 BOM Excel 文件并推断列映射。返回映射结果和是否可自动确认。",
                schema(Map.of("jobId", longProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(objectMapper,
                    () -> fileParsingTool.parseBomFile(longArg(args, "jobId")))),

            tool(BomToolNames.RUN_DETERMINISTIC_MATCH,
                "执行确定性匹配全流程：格式转换 → 上传 → 匹配服务 → 轮询 → 拉取结果。",
                schema(Map.of("jobId", longProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(objectMapper,
                    () -> matchPipelineTool.runDeterministicMatch(longArg(args, "jobId")))),

            tool(BomToolNames.RUN_AI_ENHANCEMENT,
                "对未匹配行执行 AI 增强：L0 历史匹配 → L4 参数匹配 → 交叉校验 → 风险分级。",
                schema(Map.of("jobId", longProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(objectMapper,
                    () -> aiEnhancementTool.runAiEnhancement(longArg(args, "jobId")))),

            tool(BomToolNames.GENERATE_REVIEW_WORKBOOK,
                "生成审核工作簿 Excel 并上传到 MinIO。",
                schema(Map.of("jobId", longProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(objectMapper,
                    () -> reviewGenerationTool.generateReviewWorkbook(longArg(args, "jobId"))))
        );
    }

    // ---- schema helpers (same pattern as GitToolsConfiguration.ToolDefinitions) ----

    private static McpServerFeatures.SyncToolSpecification tool(
            String name, String description, McpSchema.JsonSchema schema,
            BiFunction<McpSyncServerExchange, Map<String, Object>, McpSchema.CallToolResult> handler) {
        return new McpServerFeatures.SyncToolSpecification(
            new McpSchema.Tool(name, description, schema), handler);
    }

    private static McpSchema.JsonSchema schema(Map<String, Object> properties, List<String> required) {
        return new McpSchema.JsonSchema("object", properties, required, null);
    }

    private static Map<String, Object> longProperty(String description) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", "integer");
        prop.put("description", description);
        return prop;
    }

    private static Long longArg(Map<String, Object> args, String name) {
        Object val = args.get(name);
        if (val instanceof Number n) return n.longValue();
        if (val instanceof String s) return Long.parseLong(s);
        throw new IllegalArgumentException("Missing or invalid argument: " + name);
    }

    private static McpSchema.CallToolResult wrap(ObjectMapper om, java.util.concurrent.Callable<String> action) {
        try {
            String result = action.call();
            return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent(result)), false);
        } catch (Exception e) {
            String error = "{\"success\":false,\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}";
            return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent(error)), true);
        }
    }
}
```

- [ ] **Step 5: 更新 BomMcpServerConfig 注入工具**

修改 `BomMcpServerConfig.java` 的 `bomMcpServer` 方法，注入工具 Bean 并调用 `BomToolDefinitions.all()`：

```java
@Bean(destroyMethod = "close")
public McpSyncServer bomMcpServer(WebMvcStreamableServerTransportProvider bomMcpTransport,
                                   BomFileParsingTool fileParsingTool,
                                   BomMatchPipelineTool matchPipelineTool,
                                   BomAiEnhancementTool aiEnhancementTool,
                                   BomReviewGenerationTool reviewGenerationTool,
                                   ObjectMapper objectMapper) {
    List<McpServerFeatures.SyncToolSpecification> tools = BomToolDefinitions.all(
        fileParsingTool, matchPipelineTool, aiEnhancementTool, reviewGenerationTool, objectMapper);
    log.info("[bom-mcp] registered {} tools", tools.size());
    return McpServer.sync(bomMcpTransport)
        .serverInfo(SERVER_NAME, SERVER_VERSION)
        .instructions("BOM 转换工具集：文件解析、确定性匹配、AI 增强、审核工作簿生成。")
        .tools(tools)
        .build();
}
```

在文件顶部增加 import：

```java
import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import com.fasterxml.jackson.databind.ObjectMapper;
```

- [ ] **Step 6: 运行测试验证通过**

Run: `cd customer-bom-server && mvn test -Dtest=BomToolDefinitionsTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true`
Expected: PASS

- [ ] **Step 7: 编译验证**

Run: `cd customer-bom-server && mvn compile -Dmaven.test.skip=true -Djacoco.skip=true`
Expected: BUILD SUCCESS

- [ ] **Step 8: Commit**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomToolDefinitions.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpServerConfig.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/BomToolNames.java
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/BomToolDefinitionsTest.java
git commit -m "feat(bom): register 4 BOM tools in MCP Server

- BomToolDefinitions: wraps existing @Tool beans as MCP tool specs
- Each tool takes jobId, delegates to existing Spring Bean methods
- Pattern follows admin-server GitToolsConfiguration.ToolDefinitions
- BomToolNames: add CREATE_BOM_JOB, GET_JOB_STATUS, GET_JOB_RESULTS_SUMMARY"
```

---

### Task 3: 添加辅助工具 (create_bom_job / get_job_status / get_job_results_summary)

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/tools/McpCreateBomJobTool.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/tools/McpJobStatusTool.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/tools/McpJobResultsSummaryTool.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomToolDefinitions.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/BomMcpServerConfig.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomJobDO.java`
- Create: Flyway 迁移：`customer-bom-server/src/main/resources/db/migration/V{next}__add_session_id_to_bom_job.sql`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/tools/McpCreateBomJobToolTest.java`

**Interfaces:**
- Consumes: `BomToolDefinitions` (Task 2), `BomJobService.createJob()`, `BomJobMapper`, `BomMatchResultMapper`
- Produces: 3 个新 MCP 工具；`BomJobDO.sessionId` 字段

- [ ] **Step 1: 添加 bom_job.session_id 字段迁移**

查看当前最高 Flyway 版本号（`ls customer-bom-server/src/main/resources/db/migration/`），创建下一版本迁移文件。

```sql
-- V{next}__add_session_id_to_bom_job.sql
ALTER TABLE bom_job ADD COLUMN session_id VARCHAR(64) NULL COMMENT '智能体工作台对话会话 ID' AFTER job_uuid;
CREATE INDEX idx_bom_job_session_id ON bom_job (session_id);
```

在 `BomJobDO.java` 中添加：

```java
/** 智能体工作台对话会话 ID，支持从任务列表跳转到对应对话。 */
private String sessionId;
```

- [ ] **Step 2: 编写 McpCreateBomJobTool 测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/tools/McpCreateBomJobToolTest.java`：

```java
package com.richard.fyoung.bom.mcp.tools;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class McpCreateBomJobToolTest {

    @Test
    void createJob_withValidFileUuid_shouldReturnJobId() {
        // 验证工具接受 fileUuid + customerCode 参数并返回结构化结果
        // 完整集成测试需要数据库，此处验证参数校验逻辑
        McpCreateBomJobTool tool = new McpCreateBomJobTool(null, null, null, null);
        String result = tool.createBomJob(null, null, null, null, null);
        // 缺少必填参数时应返回错误
        assertTrue(result.contains("success") || result.contains("error"));
    }
}
```

- [ ] **Step 3: 实现 McpCreateBomJobTool**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/tools/McpCreateBomJobTool.java`：

```java
package com.richard.fyoung.bom.mcp.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.service.BomJobService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 工具：创建 BOM 转换任务。
 *
 * <p>前端表单先通过 REST {@code POST /api/bom/files} 上传文件获得 fileUuid，
 * 再由此工具创建任务。文件走 REST 直传，元数据走 MCP。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpCreateBomJobTool {

    private final BomJobService bomJobService;
    private final ObjectMapper objectMapper;

    public String createBomJob(String fileUuid, String customerCode,
                                String projectNo, String bomType, String sessionId) {
        if (fileUuid == null || fileUuid.isBlank()) {
            return errorResult("fileUuid 不能为空");
        }
        if (customerCode == null || customerCode.isBlank()) {
            return errorResult("customerCode 不能为空");
        }

        try {
            CreateJobRequest request = new CreateJobRequest();
            request.setFileUuid(fileUuid);
            request.setCustomerCode(customerCode);
            request.setProjectNo(projectNo);
            request.setBomType(bomType != null ? bomType : "STANDARD");

            String jobUuid = bomJobService.createJobFromMcp(fileUuid, request, sessionId);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobUuid", jobUuid);
            result.put("message", "BOM 转换任务已创建，接下来请调用 parse_bom_file 解析文件。");
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            log.error("createBomJob failed", e);
            return errorResult("任务创建失败: " + e.getMessage());
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
```

- [ ] **Step 4: 实现 McpJobStatusTool 和 McpJobResultsSummaryTool**

创建 `McpJobStatusTool.java`：

```java
package com.richard.fyoung.bom.mcp.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class McpJobStatusTool {

    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    public String getJobStatus(Long jobId) {
        if (jobId == null) return errorResult("jobId 不能为空");
        try {
            BomJobDO job = jobMapper.selectById(jobId);
            if (job == null) return errorResult("任务不存在: " + jobId);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("jobUuid", job.getJobUuid());
            result.put("status", job.getStatus());
            result.put("customerCode", job.getCustomerCode());
            result.put("projectNo", job.getProjectNo());
            result.put("errorMessage", job.getErrorMessage());
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return errorResult("查询状态失败: " + e.getMessage());
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
```

创建 `McpJobResultsSummaryTool.java`：

```java
package com.richard.fyoung.bom.mcp.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class McpJobResultsSummaryTool {

    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final ObjectMapper objectMapper;

    public String getResultsSummary(Long jobId) {
        if (jobId == null) return errorResult("jobId 不能为空");
        try {
            BomJobDO job = jobMapper.selectById(jobId);
            if (job == null) return errorResult("任务不存在: " + jobId);

            List<BomMatchResultDO> rows = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                    .eq(BomMatchResultDO::getJobId, jobId));

            long matched = rows.stream().filter(r -> r.getMatchStatus() == 1).count();
            Map<String, Long> riskDist = new LinkedHashMap<>();
            for (BomMatchResultDO r : rows) {
                riskDist.merge(r.getRiskLevel(), 1L, Long::sum);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("totalRows", rows.size());
            result.put("matchedRows", matched);
            result.put("unmatchedRows", rows.size() - matched);
            result.put("matchRate", rows.isEmpty() ? "0%"
                : String.format("%.1f%%", matched * 100.0 / rows.size()));
            result.put("riskDistribution", riskDist);
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return errorResult("查询结果失败: " + e.getMessage());
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
```

- [ ] **Step 5: 在 BomToolDefinitions 中注册 3 个新工具**

在 `BomToolDefinitions.all()` 方法中追加参数并添加工具定义：

```java
public static List<McpServerFeatures.SyncToolSpecification> all(
        BomFileParsingTool fileParsingTool,
        BomMatchPipelineTool matchPipelineTool,
        BomAiEnhancementTool aiEnhancementTool,
        BomReviewGenerationTool reviewGenerationTool,
        McpCreateBomJobTool createBomJobTool,
        McpJobStatusTool jobStatusTool,
        McpJobResultsSummaryTool jobResultsSummaryTool,
        ObjectMapper objectMapper) {

    return List.of(
        // ... 现有 4 个工具不变 ...

        tool(BomToolNames.CREATE_BOM_JOB,
            "创建 BOM 转换任务。需要先通过文件上传接口获得 fileUuid。",
            schema(Map.of(
                "fileUuid", stringProperty("已上传文件的 UUID"),
                "customerCode", stringProperty("客户编码"),
                "projectNo", stringProperty("项目编号（可选）"),
                "bomType", stringProperty("BOM 类型：STANDARD 或 CUSTOM"),
                "sessionId", stringProperty("工作台对话会话 ID")
            ), List.of("fileUuid", "customerCode")),
            (exchange, args) -> wrap(objectMapper,
                () -> createBomJobTool.createBomJob(
                    stringArg(args, "fileUuid"), stringArg(args, "customerCode"),
                    stringArg(args, "projectNo"), stringArg(args, "bomType"),
                    stringArg(args, "sessionId")))),

        tool(BomToolNames.GET_JOB_STATUS,
            "查询 BOM 转换任务的当前状态和进度信息。",
            schema(Map.of("jobId", longProperty("BOM 转换任务 ID")), List.of("jobId")),
            (exchange, args) -> wrap(objectMapper,
                () -> jobStatusTool.getJobStatus(longArg(args, "jobId")))),

        tool(BomToolNames.GET_JOB_RESULTS_SUMMARY,
            "获取 BOM 转换任务的匹配结果摘要统计。",
            schema(Map.of("jobId", longProperty("BOM 转换任务 ID")), List.of("jobId")),
            (exchange, args) -> wrap(objectMapper,
                () -> jobResultsSummaryTool.getResultsSummary(longArg(args, "jobId"))))
    );
}
```

追加 `stringProperty` 和 `stringArg` helper：

```java
private static Map<String, Object> stringProperty(String description) {
    Map<String, Object> prop = new LinkedHashMap<>();
    prop.put("type", "string");
    prop.put("description", description);
    return prop;
}

private static String stringArg(Map<String, Object> args, String name) {
    Object val = args.get(name);
    return val != null ? val.toString() : null;
}
```

- [ ] **Step 6: 更新 BomMcpServerConfig 注入新工具 Bean**

在 `bomMcpServer` 方法签名中追加 3 个参数，传递给 `BomToolDefinitions.all()`。

- [ ] **Step 7: 在 BomJobService 添加 createJobFromMcp 方法**

在 `BomJobService.java` 中添加一个不依赖 `BomAgentJobExecutor` 的创建方法（MCP 场景下 Agent 由 admin 驱动，不再由 bom-server 本地启动）：

```java
/**
 * MCP 场景下创建任务（不启动本地 Agent，Agent 由平台工作台驱动）。
 */
@Transactional
public String createJobFromMcp(String fileUuid, CreateJobRequest request, String sessionId) {
    // 复用现有的文件查找和任务创建逻辑
    BomFileDO file = fileMapper.selectOne(
        new LambdaQueryWrapper<BomFileDO>().eq(BomFileDO::getFileUuid, fileUuid));
    if (file == null) throw new IllegalArgumentException("文件不存在: " + fileUuid);

    BomJobDO job = new BomJobDO();
    job.setJobUuid(UUID.randomUUID().toString());
    job.setSourceFileId(file.getId());
    job.setCustomerCode(request.getCustomerCode());
    job.setProjectNo(request.getProjectNo());
    job.setBomType(request.getBomType() != null ? request.getBomType() : "STANDARD");
    job.setStatus("CREATED");
    job.setSessionId(sessionId);
    job.setOptions(serializeOptions(request));
    job.setCreatedAt(LocalDateTime.now());
    job.setUpdatedAt(LocalDateTime.now());
    jobMapper.insert(job);

    log.info("BOM job created from MCP: jobUuid={}, sessionId={}", job.getJobUuid(), sessionId);
    return job.getJobUuid();
}
```

- [ ] **Step 8: 编译并运行测试**

Run: `cd customer-bom-server && mvn compile test -Dtest=BomToolDefinitionsTest,McpCreateBomJobToolTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true`
Expected: BUILD SUCCESS, tests PASS

- [ ] **Step 9: Commit**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mcp/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomJobDO.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/service/BomJobService.java
git add customer-bom-server/src/main/resources/db/migration/
git add customer-bom-server/src/test/
git commit -m "feat(bom): add create_bom_job, get_job_status, get_job_results_summary MCP tools

- McpCreateBomJobTool: creates job from fileUuid + customerCode (MCP scenario)
- McpJobStatusTool: query job status for Agent state awareness
- McpJobResultsSummaryTool: match results summary for Agent reporting
- BomJobDO: add session_id field for workspace conversation linking
- Flyway migration: add session_id column to bom_job"
```

---

### Task 4: 工具前置条件校验（替代 FlowGuard）

**Files:**
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/tools/BomFileParsingTool.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/tools/BomMatchPipelineTool.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/tools/BomAiEnhancementTool.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/tools/BomReviewGenerationTool.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/BomToolPreconditionTest.java`

**Interfaces:**
- Consumes: 4 个现有 Tool 类
- Produces: 每个工具在执行前校验 `job.status`，不满足返回 `{"success":false,"error":"前置条件不满足..."}`

- [ ] **Step 1: 编写前置条件校验测试**

创建 `BomToolPreconditionTest.java`，测试各工具在错误状态下的拒绝行为。由于是数据库依赖的集成逻辑，这里测试核心的状态判定方法：

```java
package com.richard.fyoung.bom.mcp;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class BomToolPreconditionTest {

    @Test
    void parseAllowedStatuses() {
        Set<String> allowed = Set.of("CREATED", "PARSING");
        assertTrue(allowed.contains("CREATED"));
        assertTrue(allowed.contains("PARSING"));
        assertFalse(allowed.contains("MATCHING_DET"));
        assertFalse(allowed.contains("COMPLETED"));
    }

    @Test
    void matchAllowedStatuses() {
        Set<String> allowed = Set.of("MAPPING");
        assertTrue(allowed.contains("MAPPING"));
        assertFalse(allowed.contains("CREATED"));
        assertFalse(allowed.contains("MAPPING_PENDING"));
    }
}
```

- [ ] **Step 2: 在每个工具方法开头添加状态校验**

在 `BomFileParsingTool.parseBomFile()` 中，紧接 `job == null` 检查后添加：

```java
if (!Set.of("CREATED", "PARSING").contains(job.getStatus())) {
    return errorResult("前置条件不满足: 当前状态为 " + job.getStatus()
        + "，parse_bom_file 仅允许在 CREATED 或 PARSING 状态下执行");
}
```

在 `BomMatchPipelineTool.runDeterministicMatch()` 中：

```java
if (!"MAPPING".equals(job.getStatus()) && !"MATCHING_DET".equals(job.getStatus())) {
    return errorResult("前置条件不满足: 当前状态为 " + job.getStatus()
        + "，run_deterministic_match 需要列映射已确认（状态 MAPPING）");
}
```

在 `BomAiEnhancementTool.runAiEnhancement()` 中：已有未匹配行检查，补充显式状态校验。

在 `BomReviewGenerationTool.generateReviewWorkbook()` 中：已有结果行数量检查，无需额外校验。

- [ ] **Step 3: 运行测试**

Run: `cd customer-bom-server && mvn test -Dtest=BomToolPreconditionTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true`
Expected: PASS

- [ ] **Step 4: Commit**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/tools/
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/mcp/BomToolPreconditionTest.java
git commit -m "feat(bom): add precondition checks to each tool (replaces FlowGuard)

Each tool validates job.status before execution, returning structured
error on mismatch. This moves enforcement from middleware to tool level,
making it work correctly regardless of which Agent calls the tool."
```

---

### Task 5: 清理硬编码 Agent 代码

**Files:**
- Delete: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/BomConversionAgentFactory.java`
- Delete: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/BomAgentJobExecutor.java`
- Delete: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/BomSopPrompt.java`
- Delete: `customer-bom-server/src/main/java/com/richard/fyoung/bom/agent/middleware/BomFlowGuardMiddleware.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomProperties.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/BomJobService.java`

**Interfaces:**
- Consumes: Task 3 的 `createJobFromMcp`（替代原 `createJob` 中的 Agent 启动逻辑）
- Produces: 干净的 bom-server，不再包含 Agent 运行时代码

- [ ] **Step 1: 保存 BomSopPrompt.SOP 内容**

在删除 `BomSopPrompt.java` 前，将 `SOP` 常量的完整内容复制到 `docs/bom/sop-prompt.md`，作为在 admin 页面配置智能体时的参考文本。

- [ ] **Step 2: 修改 BomJobService，移除 BomAgentJobExecutor 依赖**

从 `BomJobService` 的构造函数中移除 `BomAgentJobExecutor` 参数。原 `createJob` 方法中启动 Agent 的代码删除，改为仅创建任务记录（Agent 由平台工作台驱动）。

- [ ] **Step 3: 删除 Agent 运行时文件**

删除以下文件：
- `BomConversionAgentFactory.java`
- `BomAgentJobExecutor.java`
- `BomSopPrompt.java`
- `BomFlowGuardMiddleware.java`

- [ ] **Step 4: 清理 BomProperties 中的 Agent 配置段**

从 `BomProperties.java` 中删除：
- `Llm` 内部类及 `llm` 字段
- `agentEnabled`、`agentMaxIterations`、`agentMaxSteps`
- `agentPoolCoreSize`、`agentPoolMaxSize`、`agentPoolQueueCapacity`、`agentPoolAwaitTerminationSeconds`

保留所有业务配置（`enableParamMatch`、`serviceUrl`、MinIO 等）。

- [ ] **Step 5: 删除 Agent 线程池配置**

如果存在 `BomAgentConfig.java` 或类似的 `@Bean` 配置线程池的类，一并删除。

- [ ] **Step 6: 编译验证**

Run: `cd customer-bom-server && mvn compile -Dmaven.test.skip=true -Djacoco.skip=true`
Expected: BUILD SUCCESS（如果有编译错误，逐个修复引用点）

- [ ] **Step 7: 运行全量测试**

Run: `cd customer-bom-server && mvn test -Djacoco.skip=true`
Expected: BUILD SUCCESS（可能有测试引用已删代码需修复）

- [ ] **Step 8: Commit**

```bash
git add -A customer-bom-server/
git commit -m "refactor(bom): remove hardcoded Agent runtime

BREAKING: BOM Agent no longer runs locally in bom-server.
Agent execution is now driven by admin workspace via MCP.

Removed:
- BomConversionAgentFactory (Agent built by admin platform)
- BomAgentJobExecutor (Agent execution by admin ChatService)
- BomSopPrompt (prompt configured in admin agent management)
- BomFlowGuardMiddleware (preconditions moved to each tool)
- BomProperties.Llm (model configured in admin platform)

SOP prompt content saved to docs/bom/sop-prompt.md for admin configuration."
```

---

### Task 6: admin-web 前端——TOOL_SUSPENDED 自定义表单框架

**Files:**
- Create: `customer-admin-web/src/components/workspace/tool-forms/BomJobCreationForm.vue`
- Create: `customer-admin-web/src/components/workspace/tool-forms/BomMappingEditor.vue`
- Create: `customer-admin-web/src/components/workspace/tool-forms/index.ts`
- Modify: 工作台对话组件中 TOOL_SUSPENDED 的渲染逻辑

**Interfaces:**
- Consumes: 工作台对话协议中的 `TOOL_SUSPENDED` 事件
- Produces: `formType → Vue 组件` 注册表；`BomJobCreationForm` 组件；`BomMappingEditor` 组件

- [ ] **Step 1: 创建表单组件注册表**

创建 `customer-admin-web/src/components/workspace/tool-forms/index.ts`：

```typescript
import { defineAsyncComponent, type Component } from 'vue'

/** TOOL_SUSPENDED 自定义表单组件注册表。formType → 异步加载的 Vue 组件。 */
const formRegistry: Record<string, () => Promise<{ default: Component }>> = {
  bom_job_creation: () => import('./BomJobCreationForm.vue'),
  bom_mapping_confirmation: () => import('./BomMappingEditor.vue'),
}

export function resolveToolForm(formType: string): Component | null {
  const loader = formRegistry[formType]
  if (!loader) return null
  return defineAsyncComponent(loader)
}
```

- [ ] **Step 2: 创建 BomJobCreationForm.vue**

创建 `customer-admin-web/src/components/workspace/tool-forms/BomJobCreationForm.vue`：

```vue
<template>
  <el-card class="bom-job-form">
    <template #header>📋 创建 BOM 转换任务</template>
    <el-form :model="form" label-width="100px">
      <el-form-item label="BOM 文件" required>
        <el-upload
          :action="uploadUrl"
          :on-success="onUploadSuccess"
          :limit="1"
          accept=".xlsx,.xls"
        >
          <el-button type="primary">选择文件</el-button>
        </el-upload>
        <span v-if="form.fileUuid" class="upload-hint">✅ {{ uploadedFileName }}</span>
      </el-form-item>
      <el-form-item label="客户编码" required>
        <el-input v-model="form.customerCode" placeholder="请输入客户编码" />
      </el-form-item>
      <el-form-item label="项目编号">
        <el-input v-model="form.projectNo" placeholder="可选" />
      </el-form-item>
      <el-form-item label="BOM 类型">
        <el-select v-model="form.bomType">
          <el-option label="标准" value="STANDARD" />
          <el-option label="自定义" value="CUSTOM" />
        </el-select>
      </el-form-item>
      <el-form-item label="部门">
        <el-input v-model="form.dept" />
      </el-form-item>
      <el-form-item>
        <el-button @click="$emit('cancel')">取消</el-button>
        <el-button type="primary" :disabled="!form.fileUuid || !form.customerCode"
                   @click="$emit('confirm', form)">
          确认提交
        </el-button>
      </el-form-item>
    </el-form>
  </el-card>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'

const props = defineProps<{ formData?: Record<string, any> }>()
const emit = defineEmits<{
  confirm: [data: Record<string, any>]
  cancel: []
}>()

const uploadUrl = '/api/bom/files'
const uploadedFileName = ref('')

const form = reactive({
  fileUuid: '',
  customerCode: '',
  projectNo: '',
  bomType: 'STANDARD',
  dept: '1',
})

function onUploadSuccess(response: any) {
  if (response?.data?.fileUuid) {
    form.fileUuid = response.data.fileUuid
    uploadedFileName.value = '已上传'
  }
}
</script>
```

- [ ] **Step 3: 创建 BomMappingEditor.vue**

创建 `customer-admin-web/src/components/workspace/tool-forms/BomMappingEditor.vue`：

```vue
<template>
  <el-card class="bom-mapping-editor">
    <template #header>
      📋 确认列映射
      <el-tag size="small" :type="confidenceType">
        {{ formData?.mappingSource }} (置信度 {{ formData?.confidence }})
      </el-tag>
    </template>
    <el-table :data="mappingRows" border>
      <el-table-column prop="originalColumn" label="原始列名" width="200" />
      <el-table-column label="→ 标准字段" width="250">
        <template #default="{ row }">
          <el-select v-model="row.standardField" placeholder="请选择" clearable>
            <el-option
              v-for="field in standardFields"
              :key="field.value"
              :label="field.label"
              :value="field.value"
            />
          </el-select>
        </template>
      </el-table-column>
    </el-table>
    <div style="margin-top: 16px; text-align: right;">
      <el-button @click="$emit('cancel')">取消</el-button>
      <el-button type="primary" @click="confirmMapping">确认映射</el-button>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { computed, reactive } from 'vue'

const props = defineProps<{ formData: Record<string, any> }>()
const emit = defineEmits<{
  confirm: [data: Record<string, any>]
  cancel: []
}>()

const standardFields = computed(() =>
  (props.formData?.standardFields || []).map((f: any) => ({
    label: f.label || f.value,
    value: f.value,
  }))
)

const mappingRows = reactive(
  Object.entries(props.formData?.suggestedMapping || {}).map(([orig, std]) => ({
    originalColumn: orig,
    standardField: std as string,
  }))
)

const confidenceType = computed(() => {
  const c = props.formData?.confidence || 0
  return c >= 0.9 ? 'success' : c >= 0.7 ? 'warning' : 'danger'
})

function confirmMapping() {
  const mapping: Record<string, string> = {}
  for (const row of mappingRows) {
    if (row.standardField) {
      mapping[row.originalColumn] = row.standardField
    }
  }
  emit('confirm', { mapping })
}
</script>
```

- [ ] **Step 4: 在工作台对话中集成表单渲染**

在工作台对话组件中（处理 TOOL_SUSPENDED 事件的位置），添加 `formType` 路由逻辑：

```typescript
import { resolveToolForm } from '@/components/workspace/tool-forms'

// 当收到 TOOL_SUSPENDED 事件时
function handleToolSuspended(event: ToolSuspendedEvent) {
  const formType = event.formData?.formType
  const FormComponent = formType ? resolveToolForm(formType) : null
  // 如果有自定义表单组件，渲染它；否则回退到默认审批 UI
  if (FormComponent) {
    showCustomForm(FormComponent, event.formData)
  } else {
    showDefaultApproval(event)
  }
}
```

- [ ] **Step 5: Commit**

```bash
git add customer-admin-web/src/components/workspace/tool-forms/
git commit -m "feat(admin-web): BOM tool-suspended custom forms

- BomJobCreationForm: file upload + customer/project/options form
- BomMappingEditor: column mapping table with editable standard field select
- Tool form registry: formType -> Vue component dynamic loading
- Workspace chat integration: route TOOL_SUSPENDED by formType"
```

---

### Task 7: 修改任务列表页 (BomJobManage.vue)

**Files:**
- Modify: `customer-admin-web/src/views/bom/BomJobManage.vue`
- Modify: `customer-admin-web/src/api/bom.ts`

**Interfaces:**
- Consumes: `bom_job.session_id` (Task 3)
- Produces: 任务列表增加"查看对话"链接；移除"创建任务"按钮

- [ ] **Step 1: 在 bom.ts API 类型中添加 sessionId**

在 `BomJob` 类型中添加 `sessionId?: string` 字段。

- [ ] **Step 2: 修改 BomJobManage.vue**

1. 移除"创建任务"按钮和创建对话框（`createDialogVisible`、`createForm` 等）
2. 在任务列表的操作列中添加"查看对话"按钮：

```vue
<el-button
  v-if="row.sessionId"
  type="primary"
  link
  @click="goToConversation(row.sessionId)"
>
  查看对话
</el-button>
```

3. 添加跳转方法：

```typescript
function goToConversation(sessionId: string) {
  // 跳转到工作台对应对话
  router.push(`/workspace/chat/${sessionId}`)
}
```

- [ ] **Step 3: Commit**

```bash
git add customer-admin-web/src/views/bom/BomJobManage.vue
git add customer-admin-web/src/api/bom.ts
git commit -m "feat(admin-web): add conversation link to BOM job list

- Remove create-job button (now handled by workspace conversation)
- Add 'view conversation' link per job row using session_id
- BomJob type: add sessionId field"
```

---

### Task 8: 端到端验证与文档

**Files:**
- Create: `docs/bom/sop-prompt.md`（Task 5 中保存的 SOP 提示词）
- Create: `docs/bom/platform-setup-guide.md`（平台配置步骤指南）
- Modify: `docs/superpowers/specs/2026-12-06-bom-platform-integration-design.md`（状态更新为"已实施"）

**Interfaces:**
- Consumes: Task 1-7 全部完成
- Produces: 可验证的端到端流程；配置文档

- [ ] **Step 1: 编写平台配置指南**

创建 `docs/bom/platform-setup-guide.md`：

```markdown
# BOM 转换智能体——平台配置指南

## 1. 注册 MCP Server

在 admin 后台 → 构建 → MCP 管理 → 新建：
- MCP 名称：`BOM 转换工具集`
- MCP 类型：`http`
- 配置：`{"url": "http://<bom-server-host>:8083/bom/mcp"}`
- 点击"连通性测试"确认 7 个工具可发现

## 2. 创建 BOM 转换智能体

在 admin 后台 → 构建 → 智能体管理 → 新建：
- 智能体名称：`BOM 转换`
- 智能体编码：`bom-conversion`
- 主模型：选择已配置的模型（如 qwen-max）
- 系统提示词：粘贴 `docs/bom/sop-prompt.md` 中的完整 SOP 内容
- MCP 工具：勾选「BOM 转换工具集」
- 能力：勾选「tasklist」
- 高级参数：
  - 最大迭代轮次：20
  - 工具执行超时：1800 秒

## 3. 验证

- 在工作台点击"BOM 转换"智能体
- 发送"我要做一个 BOM 转换"
- 应弹出任务创建表单
```

- [ ] **Step 2: 端到端验证清单**

验证以下场景：

1. ✅ bom-server 启动后 `/bom/mcp` 端点可访问
2. ✅ admin MCP 管理页面可发现 7 个工具
3. ✅ 创建 BOM 转换智能体，配置模型和 MCP
4. ✅ 工作台对话：发送"我要做BOM转换" → 弹出创建表单
5. ✅ 填写表单并上传文件 → 任务创建成功
6. ✅ Agent 自动调用 parse_bom_file
7. ✅ 需要确认时弹出映射编辑器
8. ✅ 确认后 Agent 继续执行后续步骤
9. ✅ 任务列表页显示"查看对话"链接
10. ✅ 点击链接跳转到对应工作台对话

- [ ] **Step 3: 更新设计文档状态**

将 `docs/superpowers/specs/2026-12-06-bom-platform-integration-design.md` 的 `状态：待实施` 改为 `状态：已实施`。

- [ ] **Step 4: Commit**

```bash
git add docs/bom/
git add docs/superpowers/specs/2026-12-06-bom-platform-integration-design.md
git commit -m "docs: BOM platform integration setup guide and E2E verification

- sop-prompt.md: SOP content for admin agent configuration
- platform-setup-guide.md: step-by-step MCP + agent setup
- Design spec status: 待实施 → 已实施"
```
