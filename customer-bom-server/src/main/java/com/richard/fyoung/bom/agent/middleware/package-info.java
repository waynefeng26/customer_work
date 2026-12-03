/**
 * BOM 转换 Harness 中间件（控制面第 2 层：代码强制）。
 *
 * <p>利用 AgentScope 2.0 的 {@code MiddlewareBase} 5 个 hook 位实现硬约束，
 * 确保 LLM 自主编排不会违反不可商量的业务规则。</p>
 *
 * <p>与"裸 LLM 编排"的本质区别：</p>
 * <ul>
 *   <li>第 1 层（软约束）：SOP prompt + TaskList → 引导 LLM 按正确顺序执行</li>
 *   <li><b>第 2 层（硬约束）：本包的中间件</b> → 代码断言不可违反的前置条件</li>
 *   <li>第 3 层（人工关口）：Permission System → 敏感操作转人工审批</li>
 * </ul>
 */
package com.richard.fyoung.bom.agent.middleware;
