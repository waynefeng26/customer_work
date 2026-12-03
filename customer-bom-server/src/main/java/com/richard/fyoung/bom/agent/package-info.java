/**
 * BOM 转换 HarnessAgent 编排核心。
 *
 * <p>重构自 Dify 式固定 pipeline（{@code pipeline/} 包），改为 AgentScope 2.0.5 Harness 自主编排：
 * <ul>
 *   <li>主 Agent（{@link com.richard.fyoung.bom.agent.BomConversionAgentFactory}）按 SOP 推理</li>
 *   <li>确定性节点段合并为粗粒度 {@code @Tool}（{@code tools/} 子包），LLM 一次调用拿结果</li>
 *   <li>分叉由 LLM 依据 SOP 和工具返回的结构化事实决策</li>
 *   <li>不可违反的顺序与预算约束沉入 {@code BomFlowGuardMiddleware}</li>
 * </ul>
 *
 * <p>核心原则：<b>LLM 只在真正需要判断的地方做决策，固定逻辑全部沉到工具内部</b>——
 * 既获得 Harness 的自主性，又不为确定性逻辑付推理税。</p>
 *
 * <p>拆分后：原 9 个 StepHandler 流程只剩 2~3 个 LLM 决策点
 * （列映射确认策略 + 是否启动 AI 增强 + 异常处理）。</p>
 */
package com.richard.fyoung.bom.agent;
