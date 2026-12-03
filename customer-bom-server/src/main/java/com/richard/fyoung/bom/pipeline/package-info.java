/**
 * 任务编排：状态机、任务队列、Worker 调度（P1 编排 MVP 阶段实现）。
 *
 * <p><b>⚠️ 已弃用</b>：此包的固定 pipeline 架构已被 {@code com.richard.fyoung.bom.agent}
 * 包的 HarnessAgent 自主编排方案替代。</p>
 *
 * <p>迁移映射：</p>
 * <ul>
 *   <li>{@code BomJobStateMachine} → SOP prompt + {@code BomFlowGuardMiddleware}</li>
 *   <li>{@code BomTaskQueue} + {@code BomWorkerScheduler} → {@code BomAgentJobExecutor}</li>
 *   <li>9 个 {@code StepHandler} → 4 个粗粒度 {@code @Tool}（见 {@code agent/tools/} 包）</li>
 * </ul>
 *
 * <p>本包暂时保留用于回退和对照，待 Agent 方案在灰度验证后移除。</p>
 *
 * @deprecated 使用 {@code com.richard.fyoung.bom.agent} 包替代
 */
package com.richard.fyoung.bom.pipeline;
