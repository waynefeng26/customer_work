package com.richard.fyoung.bom.mcp;

import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomJobCreationTool;
import com.richard.fyoung.bom.agent.tools.BomJobResultsSummaryTool;
import com.richard.fyoung.bom.agent.tools.BomJobStatusTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;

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
                schema(Map.of("jobId", integerProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(() -> fileParsingTool.parseBomFile(longArg(args, "jobId")))),

            tool(BomToolNames.RUN_DETERMINISTIC_MATCH,
                "执行确定性匹配全流程。"
                    + "内部完成：将客户 Excel 转换为标准模板格式 → 上传到 MinIO → "
                    + "调用现有 BOM 匹配服务（Level 1~3：编码映射/MPN/AVL）→ 轮询等待完成 → "
                    + "拉取匹配结果写入数据库。"
                    + "返回匹配统计（总行数、已匹配数、未匹配数），用于决策是否启动 AI 增强。"
                    + "此工具仅在列映射已确认后调用。",
                schema(Map.of("jobId", integerProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(() -> matchPipelineTool.runDeterministicMatch(longArg(args, "jobId")))),

            tool(BomToolNames.RUN_AI_ENHANCEMENT,
                "对未匹配行执行 AI 增强全流程。"
                    + "内部按固定顺序完成 4 个阶段：Level 0 历史确认复用 → Level 4 参数匹配（Jev 分类 + 参数抽取）→ "
                    + "交叉校验（已匹配行的参数一致性检查）→ 风险分级（逐行标注 GREEN/YELLOW/ORANGE/RED/GRAY）。"
                    + "返回增强统计，包含各阶段命中数和最终风险分布。"
                    + "此工具仅在确定性匹配有未匹配行时调用。",
                schema(Map.of("jobId", integerProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(() -> aiEnhancementTool.runAiEnhancement(longArg(args, "jobId")))),

            tool(BomToolNames.GENERATE_REVIEW_WORKBOOK,
                "生成审核工作簿 Excel 文件。"
                    + "内部完成：加载所有匹配结果行 → 按源文件行号排序 → 生成带颜色标注的审核 Excel "
                    + "（BOM 明细 / 汇总 / 候选对照 / 转换日志 Sheet）→ 上传到 MinIO。"
                    + "返回审核文件下载标识和汇总统计。"
                    + "此工具在确定性匹配（和可选的 AI 增强）完成后调用。",
                schema(Map.of("jobId", integerProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(() -> reviewGenerationTool.generateReviewWorkbook(longArg(args, "jobId")))),

            // ── 辅助工具 ──

            tool(BomToolNames.CREATE_BOM_JOB,
                "创建 BOM 转换任务。"
                    + "需要用户先通过页面上传文件获得 fileUuid，然后提供客户编码、项目号等参数。"
                    + "返回新创建的任务 ID（jobId）和任务 UUID。",
                schema(Map.of(
                    "fileUuid", stringProperty("已上传文件的 UUID"),
                    "customerCode", stringProperty("客户编码"),
                    "projectNo", stringProperty("项目号（可选）"),
                    "bomType", stringProperty("BOM 类型：OEM 或 ODM，默认 OEM"),
                    "dept", stringProperty("部门编号，默认 2"),
                    "sessionId", stringProperty("智能体会话 ID"),
                    "tenantId", stringProperty("租户 ID"),
                    "ownerId", stringProperty("任务发起人 ID")),
                    List.of("fileUuid", "customerCode")),
                (exchange, args) -> wrap(() -> jobCreationTool.createBomJob(
                    stringArg(args, "fileUuid"), stringArg(args, "customerCode"),
                    stringArg(args, "projectNo"), stringArg(args, "bomType"),
                    stringArg(args, "dept"), stringArg(args, "sessionId"),
                    stringArg(args, "tenantId"), stringArg(args, "ownerId")))),

            tool(BomToolNames.GET_JOB_STATUS,
                "查询 BOM 转换任务的当前状态。"
                    + "返回任务状态、进度信息、统计数据。可在任何时候调用以了解任务进展。",
                schema(Map.of("jobId", integerProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(() -> jobStatusTool.getJobStatus(longArg(args, "jobId")))),

            tool(BomToolNames.GET_JOB_RESULTS_SUMMARY,
                "获取 BOM 转换任务的匹配结果摘要统计。"
                    + "返回总行数、已匹配数、未匹配数、匹配率、各风险等级分布。"
                    + "此工具在确定性匹配或 AI 增强完成后调用。",
                schema(Map.of("jobId", integerProperty("BOM 转换任务 ID")), List.of("jobId")),
                (exchange, args) -> wrap(() -> jobResultsSummaryTool.getJobResultsSummary(longArg(args, "jobId"))))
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

    private static McpSchema.JsonSchema schema(Map<String, Object> properties, List<String> required) {
        return new McpSchema.JsonSchema("object", properties, required, false, Map.of(), Map.of());
    }

    private static Map<String, Object> integerProperty(String description) {
        return Map.of("type", "integer", "description", description);
    }

    private static Map<String, Object> stringProperty(String description) {
        return Map.of("type", "string", "description", description);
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

    private static McpSchema.CallToolResult wrap(ToolAction action) {
        try {
            String result = action.execute();
            return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent(result)), false);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "工具执行失败" : e.getMessage();
            return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent("{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}")), true);
        }
    }
}
