# Dify 工作流重构架构方案：AgentScope Java 2.0.5 + Harness 自主编排

> 日期：2026-12-03
> 场景：将现有 Dify 工作流（8 个节点，含条件分叉）重构为嵌入自有 Java 应用的智能体系统
> 目标形态：不复制 Dify 式固定配置流程，充分发挥 AgentScope 2.0 Harness 能力，由 LLM 自主编排、代码硬约束兜底

---

## 0. 结论摘要

**流程不再是图，而是"策略"**：原 Dify 流程翻译为主 Agent 的 SOP 提示词；确定性节点段合并为粗粒度工具；智能节点声明为子 Agent；分叉由 LLM 依据 SOP 和工具返回的结构化事实决策；不可违反的顺序与合规约束沉入 Middleware 和权限系统，由代码强制执行。

核心原则：**LLM 只在真正需要判断的地方做决策，固定逻辑全部沉到工具内部**——既获得 Harness 的自主性，又不为确定性逻辑付推理税。

## 1. 框架能力事实核查（截至 2026-12-03）

| 层面 | 事实 | 依据 |
| --- | --- | --- |
| SDK/框架层 | 2.0 无内置工作流图引擎；1.x 的 `SequentialPipeline` / `FanoutPipeline` 等 pipeline 包已整体移除 | 官方 2.0 文档及社区迁移资料 |
| SDK/框架层 | StateGraph 式节点/条件边 API 仍是社区 feature request（issue #2161，2026-07） | GitHub issue |
| 平台/服务层 | 控制台有 DESIGN → Workflows 产品（agent/team/condition/join/approval/timer/signal/subrun 节点、CEL 数据映射、草稿/发布 revision），但文档标注"预览文档，正式版本尚未发布"，且为托管平台能力，非可嵌入类库 | 官方 v2 service/workflows 文档 |
| 旧文档 Custom Workflow | 使用的图引擎是 Spring AI Alibaba StateGraph，并非 AgentScope 自有组件 | 官方 multi-agent/workflow 文档 |
| Harness 能力 | 子 Agent（spec 文件/编程式声明、同步/后台 spawn、并行 fan-out/fan-in、barrier 等待、自动反向通知、持久会话）、Middleware 5 个 hook 位、权限系统（ALLOW/ASK/DENY）、类型化事件流、Otel 追踪 | 官方 v2 harness/subagent、middleware、permission-system 文档 |

⚠️ 版本口径：以上机制均来自当前 v2 官方文档；2.0.5 的具体 API 签名以引入版本的 javadoc 为准，个别字段可能有出入。

## 2. 路线选型

| 路线 | 说明 | 结论 |
| --- | --- | --- |
| A. StateGraph 编排层 + AgentScope 节点 | Spring AI Alibaba Graph 做显式图，Dify DAG 直译 | 放弃：与"不做固定配置流程"的目标相悖 |
| B. 自研轻量 DAG 执行器 | CompletableFuture/Reactor 手写节点推进 | 放弃：同上，且重复造轮子 |
| C. 平台 Workflow 服务 | 托管平台，节点能力对口 | 放弃：需嵌入自有应用，且平台处于预览状态 |
| **D. Harness 自主编排（本方案）** | HarnessAgent 主编排 + 子 Agent + 工具 + 三层控制 | **选定**：符合嵌入式部署与自主编排诉求，是 2.0 的设计初衷 |

## 3. 总体架构

```
┌─ 接入层（自有 Spring Boot 应用）──────────────────────┐
│ Controller → RuntimeContext(sessionId/userId/业务参数) │
│ 事件流 → SSE（含子Agent暴露、审批请求事件）              │
├─ 编排核心：HarnessAgent（主 Agent）───────────────────┤
│ sysPrompt = 原 Dify 流程翻译成的 SOP（步骤+分支规则）    │
│ enableTaskList + TodoTools：任务清单驱动，防跑偏         │
│ 推理循环中自主决定：调工具 / agent_spawn 子Agent         │
├─ 能力层 ────────────────────────────────────────────┤
│ 确定性节点 → @Tool 工具（HTTP/代码/检索/模板）           │
│ 智能节点   → workspace/subagents/*.md 子Agent          │
│ 分叉点     → LLM 依据 SOP + 工具返回的结构化事实决策      │
├─ 控制面（Harness 的价值所在）─────────────────────────┤
│ Middleware：步骤预算/顺序硬校验/审计/动态注入上下文       │
│ Permission：ALLOW/ASK/DENY，敏感操作转人工审批           │
│ OtelTracingMiddleware：全链路 span                     │
└──────────────────────────────────────────────────────┘
```

数据流：请求进入 → 构造 RuntimeContext → 主 Agent 按 SOP 推理 → 调复合工具/检索工具或 spawn 子 Agent → 分叉点依据结构化事实选路 → 敏感操作触发 ASK 人工审批 → 汇聚结果 → 结构化最终回复经 SSE 流式返回。

## 4. 节点拆分与映射（粗粒度化原则）

**不要**把 8 个节点原样变成 8 个工具让 LLM 逐个排序——会平白多出 8 轮推理，延迟和 token 翻倍，还引入 8 次走偏机会。

| 原 Dify 节点 | 归宿 |
| --- | --- |
| 固定顺序的确定性节点段（代码→HTTP→模板等） | **合并成一个复合 @Tool**，内部 Java 顺序执行，LLM 一次调用拿结果 |
| 知识检索、单点查询 | 独立 @Tool（LLM 可按需多次调用，灵活性来源） |
| 上下文重的智能节点（长文分析、多轮推理） | 子 Agent：`workspace/subagents/<id>.md` 声明，文件进 Git 做版本控制 |
| IF/ELSE、问题分类器 | 取消独立节点：判断所需**事实**由工具返回（结构化字段），**走哪条路**由主 Agent 按 SOP 决策 |
| 并行分叉 | 主 Agent 同一轮推理发起多个同步 `agent_spawn`（Toolkit 默认 `parallel=true`，天然 fan-out/fan-in） |
| 汇聚/等待多分支 | 后台 spawn（`timeout_seconds=0`）+ `wait_async_results(task_ids=...)` barrier 等齐，结果直接进工具返回 |
| 迭代（Iteration） | 任务清单驱动主 Agent 循环，或子 Agent 内部循环（spec 配 `steps` 上限） |
| 结束节点 | 最终回复 + 结构化输出约定；挂 `FinalAnswerFilterMiddleware` 保证流式只出最终文本 |

拆分后预期：8 节点流程只剩 2~3 个真正的 LLM 决策点（原分叉点 + 异常处理）。

### 子 Agent 声明示例（workspace/subagents/analyzer.md）

```markdown
---
description: 长文分析专家。需要对检索结果做深度分析时使用。
steps: 8
tools: [read_file, grep_files]
# model: openai:gpt-4o-mini   # 可选：简单子任务用便宜模型
# workspace.mode: isolated    # 默认隔离，按"父会话×用户"分桶
---

你是分析子 Agent。按以下流程工作：
1. 读取输入材料
2. 输出结构化分析结论（JSON）
```

文件名即 `agent_id`，主 Agent 推理时自动可见，无需注册。需要自定义 middleware/工具实例时用 `subagentFactory(declaration, factory)` 编程式构建。

## 5. 三层控制模型（与"裸 LLM 编排"的本质区别）

### 第 1 层 · 软约束（Prompt/SOP）

- sysPrompt 写清：步骤、分支判据、每步完成标准、禁止事项、输出 schema。
- `enableTaskList(true)` + `TodoTools`：内置 `TaskReminderMiddleware` 每轮推理前把任务清单注入 `<system-reminder>`，长流程不跑偏。

### 第 2 层 · 硬约束（Middleware，代码强制）

`MiddlewareBase` 提供 5 个 hook 位：`onAgent` / `onReasoning` / `onActing` / `onModelCall` / `onSystemPrompt`。

| Hook | 本方案用途 |
| --- | --- |
| `onActing`（包裹每次工具调用） | **顺序硬校验**：如"未调用风控检查工具前，拒绝执行下单工具"，返回错误给模型自行纠正。原 Dify 不可违反的边在此变成代码断言 |
| `onAgent` | 整次运行的步数/时长/token 预算，超限熔断 |
| `onSystemPrompt` | 每轮动态注入业务上下文（租户信息、当前单据状态） |
| `onModelCall` | 模型调用日志、成本统计 |

工具级另有 `ToolkitConfig.interceptor(...)` 做参数改写、租户隔离、审计。注意：拦截器改写发生在人审批准之后，安全敏感参数改写后需再确认的，应在拦截器中挂起人审而非静默改写。

### 第 3 层 · 人工关口（Permission System）

- 敏感工具配 `ASK` 规则 → 事件流抛确认请求 → 前端审批 → `ConfirmResult` 回传继续（可附带接受建议规则，后续同类调用自动放行）。
- `DENY` 规则任何模式下不可绕过；无人值守场景用 `DONT_ASK`（ASK 自动转 DENY）。
- 直接替代 Dify 流程中的人工审核环节。

### 主 Agent 装配骨架

```java
HarnessAgent orchestrator = HarnessAgent.builder()
    .name("workflow-orchestrator")
    .model(model)
    .sysPrompt(SOP_PROMPT)              // 原流程翻译成的作业规程
    .workspace(Path.of("./workspace"))  // subagents/*.md 自动扫描
    .toolkit(bizToolkit)                // 复合工具 + 检索工具
    .enableTaskList(true)
    .middlewares(List.of(
        new OtelTracingMiddleware(),
        new FlowGuardMiddleware(),      // 自研：顺序校验 + 预算熔断
        new FinalAnswerFilterMiddleware()))
    .permissionContext(permCtx)         // 敏感操作 ASK/DENY 规则
    .build();
```

## 6. 分叉与并行的执行语义

- **同步 spawn**：`timeout_seconds > 0`（默认 30s，上限 600s），主 Agent 阻塞等待，结果作为工具结果返回；超时默认 promote 为后台任务继续跑（`timeout_promoted` + `task_id`）。
- **并行 fan-out**：同一轮推理发起多个同步 spawn，Toolkit 默认并行推进，等这批结果齐了再进下一轮推理（同步 fan-out/fan-in）。
- **后台 + barrier**：`timeout_seconds=0` 立即返回 `task_id`；必须等齐时用 `wait_async_results(task_ids="id1,id2")` 或 `wait_all=true`，结果直接写进工具返回。
- **自动反向通知**：后台任务完成后，下一轮推理前框架自动注入 `<system-reminder>`，无需 prompt 里写轮询指令。
- **硬性 SLA**：应用侧在 `RuntimeContext` 放 `AgentSpawnTool.CTX_FORCE_SYNC = true`（可选 `CTX_FORCE_SYNC_TIMEOUT_SECONDS`）强制同步 + 硬超时，超时中断不转后台——对外接口时延由应用兜底，不赌 LLM 的选择。

```java
RuntimeContext ctx = RuntimeContext.builder()
    .sessionId("s-1")
    .put(AgentSpawnTool.CTX_FORCE_SYNC, true)
    .put(AgentSpawnTool.CTX_FORCE_SYNC_TIMEOUT_SECONDS, 120)
    .build();
```

- **有状态子 Agent**：声明 `persistSession(true)`，按 `(userId, parentSessionId, agentId, label)` 确定性复用实例与历史；不需要时 `agent_release` 显式释放。

## 7. 工程可靠性要点

1. **子 Agent 隔离与限额**：spec 配 `steps`（单次最大迭代数）、`tools` 白名单、独立 `model`；默认 ISOLATED 工作区按"父会话×用户"分桶，互不污染。
2. **失败语义**：同步超时 promote 后台 = 自带"降级不阻塞"；`task_cancel` 取消；`enable_pending_tool_recovery` 处理悬空工具调用恢复。
3. **可观测**：`OtelTracingMiddleware` 自动生成 `invoke_agent → chat → execute_tool` 嵌套 span 树（agent 名、session、模型、token、工具入参），用于审查每次运行实际走的路径。Spring Boot 已注册 GlobalOpenTelemetry 时直接复用。
4. **流式体验**：类型化事件流对接 SSE；`SubagentExposedEvent` 支持"分支对话"（用户直接与暴露的子 Agent 交互）；`FinalAnswerFilterMiddleware` 过滤中间轮次文本。
5. **回归验收**：用 Dify 历史输入做 golden case，验收标准为"最终结果一致 + 关键工具调用轨迹合规"（用事件流断言，如风控工具必在下单工具之前），而非逐节点输出比对。

## 8. 代价与风险

| 风险 | 应对 |
| --- | --- |
| 不可复现性：同样输入可能走不同路径 | 合规上要求固定可审计的环节，沉到复合工具或 `onActing` 硬校验，不只靠 prompt |
| 成本与延迟：每个决策点多一轮推理 | 粗粒度化拆分，固定段合并复合工具；简单子任务用便宜模型 |
| LLM 选异步导致接口时延不可控 | `CTX_FORCE_SYNC` + 硬超时兜底 |
| 2.0.5 与当前文档 API 出入 | 以引入版本 javadoc 为准，装配层隔离框架 API |
| 长流程上下文膨胀 | 子 Agent 隔离上下文 + 压缩配置（compaction 可按子 Agent 单独配置） |

## 9. 迁移实施步骤

1. 导出 Dify DSL（YAML），整理节点清单、变量依赖、分支条件。
2. 按第 4 节原则产出拆分清单：复合工具边界、独立工具、子 Agent 列表、LLM 决策点。
3. 先实现确定性复合工具与检索工具（纯 Java，可单测），不碰 LLM。
4. 编写 SOP sysPrompt（原流程原样翻译，prompt 不"顺手优化"）+ 子 Agent spec 文件。
5. 实现 FlowGuardMiddleware（顺序断言 + 预算）与权限规则。
6. 接通 SSE 事件流与人工审批回路。
7. golden case 回归：结果等价 + 轨迹合规断言；观察 Otel span 树修正 SOP。
8. 灰度切流，保留 Dify 回退通道至验收通过。

## 10. 待确认项（需结合实际 8 节点内容细化）

- 8 个节点的具体类型与分叉条件（决定复合工具边界与决策点数量）
- 哪些环节有合规级"顺序不可违反"要求（决定 FlowGuard 断言清单）
- 是否需要人工审批环节及其交互端（决定 ASK 规则与前端回路）
- 对外接口 SLA（决定强制同步与超时参数）
- 子任务模型选型与成本预算

## 参考文档

- 子 Agent：https://java.agentscope.io/v2/zh/docs/harness/subagent.html
- Middleware：https://java.agentscope.io/v2/zh/docs/building-blocks/middleware.html
- 权限系统：https://java.agentscope.io/v2/zh/docs/building-blocks/permission-system.html
- 平台 Workflow（预览）：https://java.agentscope.io/v2/zh/service/workflows
- StateGraph API feature request：https://github.com/agentscope-ai/agentscope-java/issues/2161

---

内容由 AI 生成
