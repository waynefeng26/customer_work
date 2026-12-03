/**
 * BOM 转换粗粒度复合工具（Harness 能力层）。
 *
 * <p>核心设计原则（来自重构方案 §4）：</p>
 * <blockquote>
 * 不要把 8 个节点原样变成 8 个工具让 LLM 逐个排序——
 * 会平白多出 8 轮推理，延迟和 token 翻倍，还引入 8 次走偏机会。
 * </blockquote>
 *
 * <p>映射关系：</p>
 * <table>
 *   <tr><th>原 StepHandler</th><th>归宿</th></tr>
 *   <tr><td>ParsingStepHandler + MappingStepHandler</td><td>{@link com.richard.fyoung.bom.agent.tools.BomFileParsingTool}</td></tr>
 *   <tr><td>MatchingDetStepHandler + AssemblingStepHandler</td><td>{@link com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool}</td></tr>
 *   <tr><td>HistoryDetStepHandler + MatchingParamStepHandler + CrossCheckStepHandler + RiskGradingStepHandler</td><td>{@link com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool}</td></tr>
 *   <tr><td>ReviewProcessingStepHandler（生成部分）</td><td>{@link com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool}</td></tr>
 * </table>
 *
 * <p>拆分后：原 9 个步骤 → 4 个工具 → 2~3 个 LLM 决策点。</p>
 */
package com.richard.fyoung.bom.agent.tools;
