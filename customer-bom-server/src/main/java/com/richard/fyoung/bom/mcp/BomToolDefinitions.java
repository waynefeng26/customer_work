package com.richard.fyoung.bom.mcp;

import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomJobCreationTool;
import com.richard.fyoung.bom.agent.tools.BomJobResultsSummaryTool;
import com.richard.fyoung.bom.agent.tools.BomJobStatusTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * 将 BOM 现有的 4 个 @Tool bean 包装为 MCP 工具规范。
 *
 * <p>每个 MCP 工具代理调用对应 bean 的方法，输入 jobId、输出 JSON 字符串。
 * 与 admin-server 的 {@code ToolDefinitions} 同一模式。</p>
 */
public final class BomToolDefinitions {

    private static final Logger log = LoggerFactory.getLogger(BomToolDefinitions.class);

    private BomToolDefinitions() {}

    public static List<McpServerFeatures.SyncToolSpecification> all(
            BomFileParsingTool fileParsingTool,
            BomMatchPipelineTool matchPipelineTool,
            BomAiEnhancementTool aiEnhancementTool,
            BomReviewGenerationTool reviewGenerationTool,
            BomJobCreationTool jobCreationTool,
            BomJobStatusTool jobStatusTool,
            BomJobResultsSummaryTool jobResultsSummaryTool) {
        return List.of(
            tool(BomToolNames.PARSE_BOM_FILE,
                "解析客户上传的 BOM Excel 文件并推断列映射。"
                    + "内部完成：读取 Excel → 解析 sheet 和表头候选 → 推断列映射（标准模板精确匹配 / 客户历史模板 / AI 推断）。"
                    + "返回解析结果和映射推断结果，包含映射来源、置信度、是否可自动确认。",
                jobIdWithTenantSchema("BOM 转换任务 ID"),
                (exchange, args) -> wrapWithTenant(args, () -> fileParsingTool.parseBomFile(longArg(args, "jobId")))),

            tool(BomToolNames.RUN_DETERMINISTIC_MATCH,
                "执行确定性匹配全流程。"
                    + "内部完成：将客户 Excel 转换为标准模板格式 → 上传到 MinIO → "
                    + "调用现有 BOM 匹配服务（Level 1~3：编码映射/MPN/AVL）→ 轮询等待完成 → "
                    + "拉取匹配结果写入数据库。"
                    + "返回匹配统计（总行数、已匹配数、未匹配数），用于决策是否启动 AI 增强。"
                    + "此工具仅在列映射已确认后调用。",
                jobIdWithTenantSchema("BOM 转换任务 ID"),
                (exchange, args) -> wrapWithTenant(args, () -> matchPipelineTool.runDeterministicMatch(longArg(args, "jobId")))),

            tool(BomToolNames.RUN_AI_ENHANCEMENT,
                "对未匹配行执行 AI 增强全流程。"
                    + "内部按固定顺序完成 4 个阶段：Level 0 历史确认复用 → Level 4 参数匹配（Jev 分类 + 参数抽取）→ "
                    + "交叉校验（已匹配行的参数一致性检查）→ 风险分级（逐行标注 GREEN/YELLOW/ORANGE/RED/GRAY）。"
                    + "返回增强统计，包含各阶段命中数和最终风险分布。"
                    + "此工具仅在确定性匹配有未匹配行时调用。",
                jobIdWithTenantSchema("BOM 转换任务 ID"),
                (exchange, args) -> wrapWithTenant(args, () -> aiEnhancementTool.runAiEnhancement(longArg(args, "jobId")))),

            tool(BomToolNames.GENERATE_REVIEW_WORKBOOK,
                "生成审核工作簿 Excel 文件。"
                    + "内部完成：加载所有匹配结果行 → 按源文件行号排序 → 生成带颜色标注的审核 Excel "
                    + "（BOM 明细 / 汇总 / 候选对照 / 转换日志 Sheet）→ 上传到 MinIO。"
                    + "返回审核文件下载标识和汇总统计。"
                    + "此工具在确定性匹配（和可选的 AI 增强）完成后调用。",
                jobIdWithTenantSchema("BOM 转换任务 ID"),
                (exchange, args) -> wrapWithTenant(args, () -> reviewGenerationTool.generateReviewWorkbook(longArg(args, "jobId")))),

            // ── 辅助工具 ──

            tool(BomToolNames.CREATE_BOM_JOB,
                "创建 BOM 转换任务。"
                    + "当用户表达创建BOM任务的意图时，必须立即调用此工具（无需携带任何参数），"
                    + "系统会自动弹出可视化表单供用户填写文件和参数信息。"
                    + "切勿在聊天中询问参数，始终通过调用工具触发表单。"
                    + "用户通过表单提交参数后，再次调用此工具并传入表单 JSON 中的所有字段即可创建任务。",
                schema(createJobProperties(), List.of()),
                (exchange, args) -> wrapWithTenant(args, () -> jobCreationTool.createBomJob(
                    stringArg(args, "fileUuid"), stringArg(args, "customerCode"),
                    stringArg(args, "projectNo"), stringArg(args, "bomType"),
                    stringArg(args, "dept"),
                    stringArg(args, "custVersionNo"), stringArg(args, "remark"),
                    listOrStringArg(args, "materialStatus"), stringArg(args, "mergeTags"),
                    stringArg(args, "excludeCustomerSupply"), stringArg(args, "excludeLoa"),
                    stringArg(args, "amlMatchBrand"),
                    stringArg(args, "sessionId"),
                    stringArg(args, "tenantId"), stringArg(args, "ownerId")))),

            tool(BomToolNames.GET_JOB_STATUS,
                "查询 BOM 转换任务的当前状态。"
                    + "返回任务状态、进度信息、统计数据。可在任何时候调用以了解任务进展。",
                jobIdWithTenantSchema("BOM 转换任务 ID"),
                (exchange, args) -> wrapWithTenant(args, () -> jobStatusTool.getJobStatus(longArg(args, "jobId")))),

            tool(BomToolNames.GET_JOB_RESULTS_SUMMARY,
                "获取 BOM 转换任务的匹配结果摘要统计。"
                    + "返回总行数、已匹配数、未匹配数、匹配率、各风险等级分布。"
                    + "此工具在确定性匹配或 AI 增强完成后调用。",
                jobIdWithTenantSchema("BOM 转换任务 ID"),
                (exchange, args) -> wrapWithTenant(args, () -> jobResultsSummaryTool.getJobResultsSummary(longArg(args, "jobId"))))
        );
    }

    // ── 内部辅助方法 ──

    private static McpServerFeatures.SyncToolSpecification tool(
            String name, String description, McpSchema.JsonSchema schema,
            BiFunction<McpSyncServerExchange, Map<String, Object>, McpSchema.CallToolResult> handler) {
        return new McpServerFeatures.SyncToolSpecification(
            McpSchema.Tool.builder()
                .name(name)
                .description(description)
                .inputSchema(schema)
                .build(),
            handler);
    }

    /** jobId（required）+ tenantId（optional，由系统自动注入）的复合 schema。 */
    private static McpSchema.JsonSchema jobIdWithTenantSchema(String jobIdDescription) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("jobId", integerProperty(jobIdDescription));
        properties.put("tenantId", stringProperty("租户 ID，由系统自动注入"));
        return schema(properties, List.of("jobId"));
    }

    private static McpSchema.JsonSchema schema(Map<String, Object> properties, List<String> required) {
        return new McpSchema.JsonSchema("object", properties, required, false, Map.of(), Map.of());
    }

    private static Map<String, Object> integerProperty(String description) {
        return Map.of("type", "integer", "description", description);
    }

    private static Map<String, Object> stringProperty(String description) {
        return Map.of("type", "string", "description", description);
    }

    /** create_bom_job 的入参 schema，字段与"新建任务"表单提交的 JSON 一一对应。 */
    private static Map<String, Object> createJobProperties() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("fileUuid", stringProperty("已上传文件的 UUID，由表单提交后提供"));
        p.put("customerCode", stringProperty("客户编号，由表单提交后提供"));
        p.put("projectNo", stringProperty("项目编号（可选）"));
        p.put("custVersionNo", stringProperty("客户版本号（可选）"));
        p.put("remark", stringProperty("备注（可选）"));
        p.put("bomType", stringProperty("BOM 类型：OEM 或 ODM，默认 OEM"));
        p.put("dept", stringProperty("所属部门：2=10-传统家电，1=20-汽车电子；默认 2"));
        p.put("materialStatus", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "物料状态（可多选）：CA=试产，AP=批量，YF=研发，NA=测试；默认 [CA, AP]"));
        p.put("mergeTags", integerProperty("合并位号：1=是，0=否，2=是但物料等级不同的不合并；默认 1"));
        p.put("excludeCustomerSupply", booleanProperty("过滤客供料，默认 true"));
        p.put("excludeLoa", booleanProperty("过滤客户专用料标识，默认 true"));
        p.put("amlMatchBrand", booleanProperty("AVL 匹配需要匹配品牌，默认 false"));
        p.put("sessionId", stringProperty("智能体会话 ID，由系统自动注入"));
        p.put("tenantId", stringProperty("租户 ID，由系统自动注入"));
        p.put("ownerId", stringProperty("任务发起人 ID，由系统自动注入"));
        return p;
    }

    private static Map<String, Object> booleanProperty(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    /** 数组参数转成逗号分隔字符串；非数组原样 toString。 */
    private static String listOrStringArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof java.util.Collection<?> items) {
            return items.stream().filter(java.util.Objects::nonNull)
                .map(Object::toString).collect(java.util.stream.Collectors.joining(","));
        }
        return value.toString();
    }

    private static String stringArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : value.toString();
    }

    private static long longArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            throw new IllegalArgumentException("参数 " + key + " 不能为空");
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(value.toString());
    }

    @FunctionalInterface
    private interface ToolAction {
        String execute();
    }

    /**
     * 执行工具逻辑，从 args 中提取 tenantId 并设置 {@link TenantContext}。
     *
     * <p>MCP 端点 {@code /bom/mcp} 不经过 Servlet 拦截器链（路径不匹配 {@code /api/bom/**}），
     * 且 MCP 框架将同步工具包装为 {@code Mono.fromCallable().subscribeOn(boundedElastic)}，
     * 即使请求线程有 TenantContext 也会在线程切换时丢失。因此在工具执行入口显式设置。</p>
     *
     * <p>tenantId 由 admin-server 侧的 {@code FormBridgeToolkit} 自动注入到工具参数中，
     * 无需 LLM 或前端手动传递。</p>
     */
    private static McpSchema.CallToolResult wrapWithTenant(Map<String, Object> args, ToolAction action) {
        String tenantId = stringArg(args, "tenantId");
        if (tenantId == null || tenantId.isBlank()) {
            log.warn("[bom-mcp] tenantId missing in tool args, falling back to 'default'");
            tenantId = "default";
        }
        try {
            String result = TenantContext.callWith(tenantId, action::execute);
            return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent(result)), false);
        } catch (Throwable e) {
            // 用 Throwable 而不是 Exception 兜底：NoClassDefFoundError 等 LinkageError 属于 Error，
            // Reactor 的 throwIfFatal 会把它当致命错误直接抛出，工具的 Mono 既不成功也不失败，
            // MCP 响应永远发不出去，调用方只能干等到超时。这里转成 isError 结果，让调用方立刻看到真实原因。
            log.error("[bom-mcp] tool execution failed", e);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent("{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}")), true);
        }
    }
}
