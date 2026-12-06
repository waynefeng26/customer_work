package com.richard.fyoung.bom.agent;

/**
 * BOM Agent 工具名的唯一来源。
 *
 * <p>同一个名字出现在两处，必须一致：</p>
 * <ul>
 *   <li>{@code @Tool(name = ...)}：AgentScope 工具注解中的名字</li>
 *   <li>{@code BomToolDefinitions}：MCP Server 注册的工具名</li>
 * </ul>
 *
 * <p>agentscope 的 {@code @Tool} 不写 {@code name} 时默认取 Java 方法名（camelCase），
 * 而 SOP 用的是 snake_case。{@code @Tool} 显式引用这里的常量，
 * 重命名方法不会再悄悄改变对外工具名。</p>
 */
public final class BomToolNames {

    private BomToolNames() {}

    public static final String PARSE_BOM_FILE = "parse_bom_file";
    public static final String RUN_DETERMINISTIC_MATCH = "run_deterministic_match";
    public static final String RUN_AI_ENHANCEMENT = "run_ai_enhancement";
    public static final String GENERATE_REVIEW_WORKBOOK = "generate_review_workbook";

    // ── 辅助工具（平台化新增） ──

    public static final String CREATE_BOM_JOB = "create_bom_job";
    public static final String GET_JOB_STATUS = "get_job_status";
    public static final String GET_JOB_RESULTS_SUMMARY = "get_job_results_summary";
}
