package com.richard.fyoung.bom.agent;

/**
 * BOM Agent 工具名的唯一来源。
 *
 * <p>同一个名字同时出现在三处，必须一致：</p>
 * <ul>
 *   <li>{@code @Tool(name = ...)}：模型在 tool schema 里实际看到的名字</li>
 *   <li>{@link BomSopPrompt#SOP}：SOP 文本里要求模型调用的名字</li>
 *   <li>{@code BomFlowGuardMiddleware}：顺序校验按此名字记录/查找</li>
 * </ul>
 *
 * <p>agentscope 的 {@code @Tool} 不写 {@code name} 时默认取 Java 方法名（camelCase），
 * 而 SOP 用的是 snake_case，两者曾经不一致：模型按 SOP 调用不存在的工具名。
 * 现在 {@code @Tool} 显式引用这里的常量，重命名方法不会再悄悄改变对外工具名。</p>
 */
public final class BomToolNames {

    private BomToolNames() {}

    public static final String PARSE_BOM_FILE = "parse_bom_file";
    public static final String RUN_DETERMINISTIC_MATCH = "run_deterministic_match";
    public static final String RUN_AI_ENHANCEMENT = "run_ai_enhancement";
    public static final String GENERATE_REVIEW_WORKBOOK = "generate_review_workbook";
}
