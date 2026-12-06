# BOM 转换从硬编码走向平台可配置——设计文档

> 日期：2026-12-06  
> 状态：待实施  
> 路径：B 路径——融入智能体工作台

## 1. 背景与目标

### 1.1 现状

`customer-bom-server` 的 BOM 转换功能作为独立硬编码模块运行，完全绕过了 customer_work
智能体管理平台已有的构建基础设施：

| 维度 | 当前实现 | 问题 |
|---|---|---|
| 模型 | `BomProperties.Llm` 自己配 | 不走平台模型配置（`ai_model_config`）|
| 提示词 | `BomSopPrompt.SOP` Java 常量 | 改提示词需要改代码、重新部署 |
| 工具 | 4 个 `@Tool` 硬编码注册 | 不走平台 MCP/系统工具体系 |
| Agent | `BomConversionAgentFactory` 硬编码构建 | 不走平台智能体管理（`ai_agent`）|
| 接口 | 独立 REST Controller | 不走平台渠道接入体系 |
| 前端 | `BomJobManage.vue` 独立页面 | 与平台工作台无关 |

### 1.2 目标

BOM 转换智能体可以在管理平台上通过**选模型、挂工具、写提示词**的方式配置构建：

- 模型变更：admin 页面切换，立即生效，无需部署
- 提示词变更：admin 页面编辑保存，立即生效
- 工具变更：MCP 刷新发现 → 勾选挂到智能体
- 用户体验：在智能体工作台内通过对话完成 BOM 转换全流程

## 2. 关键设计决策

以下决策在 brainstorming 阶段逐一确认：

| 决策点 | 选择 | 理由 |
|---|---|---|
| 列映射确认交互 | 工具审批机制（`TOOL_SUSPENDED`） | 复用平台已有能力，前端弹出映射编辑表单 |
| 任务参数收集 | 工具审批机制 + 结构化表单 | 创建任务时 SUSPEND 弹出表单（文件+客户+项目+选项）|
| 任务历史 | 对话即任务 + 保留列表页总览 | 每次对话对应一个任务；列表页可点击跳转到对话 |
| 部署拓扑 | bom-server 独立运行 + MCP HTTP | 服务分离，各自独立部署升级 |

## 3. 整体架构

```
┌──────────────────────────────────────────────────────────────────┐
│                     admin-server (已有)                           │
│  ┌─────────────┐  ┌──────────────────┐  ┌────────────────────┐  │
│  │ 智能体管理   │  │ AdminAgentInstance│  │ ChatService        │  │
│  │ (ai_agent)  │→│ Factory (已有)    │→│ (工作台对话, 已有)  │  │
│  │ 配置BOM智能体│  │ 读DB→建Agent+MCP │  │ 流式对话+事件推送  │  │
│  └─────────────┘  └──────────────────┘  └────────────────────┘  │
│                           ↓ MCP HTTP                            │
│  ┌──────────────────────────────────────────────────────────────┐│
│  │                   MCP Client (框架已有)                       ││
│  └──────────────────────────────────────────────────────────────┘│
└───────────────────────────────┬──────────────────────────────────┘
                                │ Streamable-HTTP
┌───────────────────────────────▼──────────────────────────────────┐
│                   customer-bom-server                             │
│  ┌────────────────────────────────────────────────────────────┐  │
│  │                   MCP Server (新增)                         │  │
│  │  ┌──────────────┐ ┌───────────────┐ ┌──────────────────┐  │  │
│  │  │parse_bom_file│ │run_det_match  │ │run_ai_enhancement│  │  │
│  │  └──────────────┘ └───────────────┘ └──────────────────┘  │  │
│  │  ┌──────────────────┐ ┌──────────────┐ ┌──────────────┐  │  │
│  │  │gen_review_workbook│ │create_bom_job│ │get_job_status│  │  │
│  │  └──────────────────┘ └──────────────┘ └──────────────┘  │  │
│  └────────────────────────────────────────────────────────────┘  │
│  ┌─────────────────────────────────────────────────────────────┐ │
│  │ 业务逻辑不变: Excel解析 / 匹配服务 / AI增强 / MinIO / DB   │ │
│  └─────────────────────────────────────────────────────────────┘ │
└──────────────────────────────────────────────────────────────────┘
```

**核心要点**：

- **Agent 运行在 admin-server**：复用 `AdminAgentInstanceFactory` → `AgentInstanceCache`
  → `ChatService` 整条已有链路，无需新建 Agent 运行时
- **工具运行在 bom-server**：通过 MCP Streamable-HTTP 协议远程调用，业务代码零改动
- **配置在 admin 页面**：模型、提示词、工具绑定、高级参数全部走 `ai_agent` 表

## 4. MCP 工具集设计

### 4.1 Agent 工具（Agent 自主调用）

| 工具名 | 描述 | 对应现有代码 | TOOL_SUSPENDED |
|---|---|---|---|
| `create_bom_job` | 创建 BOM 转换任务 | `BomJobService.createJob` | **是**——弹出任务创建表单 |
| `parse_bom_file` | 解析 Excel 并推断列映射 | `BomFileParsingTool` | 条件性——`autoConfirm=false` 时弹出映射编辑器 |
| `run_deterministic_match` | 确定性匹配全流程 | `BomMatchPipelineTool` | 否 |
| `run_ai_enhancement` | AI 增强匹配 | `BomAiEnhancementTool` | 否 |
| `generate_review_workbook` | 生成审核工作簿 | `BomReviewGenerationTool` | 否 |

### 4.2 辅助工具（Agent 查询/状态感知）

| 工具名 | 描述 | 场景 |
|---|---|---|
| `get_job_status` | 查询任务当前状态和进度 | Agent 恢复执行时感知当前状态 |
| `get_job_results_summary` | 获取匹配结果摘要统计 | Agent 生成最终报告 |

### 4.3 TOOL_SUSPENDED 表单

**任务创建表单**（`create_bom_job` 触发）：

工具返回的 suspend 数据包含 `formType: "bom_job_creation"` 和字段定义：

- `file`：文件上传（必填），BOM Excel 文件
- `customerCode`：下拉选择（必填），客户编码列表动态加载
- `projectNo`：文本输入，项目编号
- `bomType`：下拉选择，BOM 类型（STANDARD / CUSTOM）
- `dept`：文本输入，部门（默认 "1"）

用户填写后确认，表单数据作为工具输入参数回传给 Agent。

**列映射确认表单**（`parse_bom_file` 条件触发）：

工具在 `autoConfirm=false` 时返回 suspend 数据，包含 `formType: "bom_mapping_confirmation"` 和：

- `originalColumns`：原始 Excel 列名列表
- `standardFields`：标准字段列表（带描述）
- `suggestedMapping`：AI 推断的映射（`原始列名 → 标准字段`）
- `mappingSource`：映射来源（PROFILE / AI / STANDARD_TEMPLATE）
- `confidence`：置信度

前端渲染为可编辑的映射表格，用户可调整映射关系并确认。

### 4.4 前置条件校验（替代 FlowGuard）

每个工具在 MCP 层面自行校验 job 状态，不满足时返回结构化错误：

```json
{"success": false, "error": "前置条件不满足: 当前状态为 CREATED，需先完成文件解析"}
```

| 工具 | 允许的 job 状态 |
|---|---|
| `parse_bom_file` | CREATED, PARSING |
| `run_deterministic_match` | MAPPING（映射已确认）|
| `run_ai_enhancement` | 确定性匹配完成后（有匹配结果存在）|
| `generate_review_workbook` | 有匹配结果存在 |

Agent 收到错误后根据 SOP 判断如何处理（报告错误 / 告知用户）。

## 5. 用户交互流程

### 5.1 完整流程（对话视角）

```
用户打开"BOM 转换"智能体 → 进入对话界面

用户: "我要做一个 BOM 转换"

Agent: 调用 create_bom_job → TOOL_SUSPENDED
       前端弹出任务创建表单（文件+客户+项目+选项）

用户: 填写表单，点击确认

Agent: 任务已创建（jobId=123）
       "任务已创建，正在解析 BOM 文件..."
       调用 parse_bom_file(jobId=123)

── autoConfirm=true（标准模板精确匹配）──
Agent: "文件解析完成，列映射已自动确认。"
       调用 run_deterministic_match(jobId=123)

── autoConfirm=false（需用户确认）──
Agent: parse_bom_file → TOOL_SUSPENDED
       前端弹出列映射编辑器
用户: 调整映射，点击确认
Agent: "列映射已确认。"
       调用 run_deterministic_match(jobId=123)

Agent: "确定性匹配完成：总计 500 行，已匹配 420 行，未匹配 80 行。"

── unmatchedRows > 0 且 enableParamMatch=true ──
Agent: "检测到 80 行未匹配，正在启动 AI 增强..."
       调用 run_ai_enhancement(jobId=123)
       "AI 增强完成：L0 命中 30 行，L4 命中 25 行。"

Agent: "正在生成审核工作簿..."
       调用 generate_review_workbook(jobId=123)
       "✅ BOM 转换完成！
        匹配率：95.0%（475/500）
        风险分布：GREEN 420 | YELLOW 30 | ORANGE 25 | GRAY 25
        审核工作簿已生成，请下载审核。"
```

### 5.2 任务列表页（保留改造）

- 保留 `BomJobManage.vue` 中的列表功能作为总览入口
- 每条任务增加"查看对话"链接，跳转到工作台对应会话
- `bom_job` 表新增 `session_id` 字段关联工作台对话会话
- 移除列表页中的"创建任务"入口（已由工作台对话替代）

## 6. 改造范围

### 6.1 不变的部分

| 文件/模块 | 理由 |
|---|---|
| BOM 业务逻辑（`ExcelConvertService`、`BomServiceClient`、匹配/增强/审核全链路） | 纯业务代码 |
| 数据库表结构（`bom_job`、`bom_match_result` 等主体） | 仅新增 `session_id` 字段 |
| MinIO 存储路径和文件管理 | 不变 |
| `BomProperties` 中的业务配置（`enableParamMatch`、匹配服务地址等） | 业务参数 |

### 6.2 bom-server 侧变更

| 变更类型 | 文件/组件 | 说明 |
|---|---|---|
| **新增** | `BomMcpServerConfig` | MCP Server 配置（Streamable-HTTP 传输），注册 7 个工具 |
| **新增** | `create_bom_job` 工具 | 整合文件上传 + 任务创建，支持 TOOL_SUSPENDED 表单 |
| **新增** | `get_job_status` 工具 | 查询任务状态 |
| **新增** | `get_job_results_summary` 工具 | 获取结果摘要 |
| **重构** | `BomFileParsingTool` | 加入前置状态校验；`autoConfirm=false` 时返回 SUSPEND 数据 |
| **重构** | `BomMatchPipelineTool` | 加入前置状态校验 |
| **重构** | `BomAiEnhancementTool` | 加入前置状态校验 |
| **重构** | `BomReviewGenerationTool` | 加入前置状态校验 |
| **删除** | `BomConversionAgentFactory` | Agent 不再由 bom-server 创建 |
| **删除** | `BomAgentJobExecutor` | Agent 执行改由 admin 工作台驱动 |
| **删除** | `BomSopPrompt` | 提示词迁入 admin 页面配置 |
| **删除** | `BomFlowGuardMiddleware` | 逻辑已下沉到各工具内部 |
| **删除** | `BomProperties.Llm` 配置段 | 模型走平台配置 |
| **修改** | `bom_job` 表 | 新增 `session_id` 字段 |

### 6.3 admin-server 侧变更

| 变更类型 | 文件/组件 | 说明 |
|---|---|---|
| **扩展** | `ChatService` / 前端协议 | 支持 BOM 工具的 TOOL_SUSPENDED 自定义表单（`formType` 路由） |
| **新增** | Flyway 迁移 | 预置 BOM MCP 配置记录到 `ai_mcp`（可选，也可手工在页面创建） |

### 6.4 admin-web 前端侧变更

| 变更类型 | 文件/组件 | 说明 |
|---|---|---|
| **新增** | `BomJobCreationForm.vue` | 任务创建表单组件（文件上传+客户选择+项目填写+选项） |
| **新增** | `BomMappingEditor.vue` | 列映射确认编辑器组件 |
| **扩展** | 工作台 TOOL_SUSPENDED 渲染 | 根据 `formType` 动态加载对应表单组件 |
| **修改** | `BomJobManage.vue` | 增加"查看对话"链接；移除"创建任务"按钮 |

## 7. 关键技术点

### 7.1 长耗时工具处理

`run_deterministic_match` 内部轮询匹配服务可能耗时 10–20 分钟。

**解法**：
- Agent 配置 `toolTimeoutSeconds = 1800`（30 分钟）
- 前端对话区显示进度提示："正在等待匹配服务处理..."
- （P2 可选）MCP 工具内部可周期性发送 `notifications/progress`（MCP 协议支持）

### 7.2 TOOL_SUSPENDED 自定义表单机制

当前平台的 TOOL_SUSPENDED 主要用于简单审批。BOM 需要带表格编辑的复杂表单。

**扩展方式**：
- MCP 工具的 suspend 响应中带 `formType` 和 `formData` 字段
- 前端维护一个表单组件注册表（`formType → Vue 组件`）
- 渲染 TOOL_SUSPENDED 时，根据 `formType` 查注册表加载组件
- 通用的简单审批是 `formType` 为空时的默认行为
- 此机制可扩展——未来其他智能体也可注册自定义表单

### 7.3 会话与任务关联

- `bom_job` 新增 `session_id varchar(64)` 字段
- `create_bom_job` 工具从 MCP 请求上下文中获取 `sessionId` 并写入
- 任务列表页通过 `session_id` 生成工作台对话跳转链接
- 对话会话通过 `jobId`（工具参数传递）关联到具体任务

### 7.4 文件上传通道

MCP 协议本身不适合传输大文件（Excel 通常几百 KB 到几 MB）。解法：

- `create_bom_job` 工具的 TOOL_SUSPENDED 表单中，文件上传组件直接调用 bom-server
  的 `POST /api/bom/files/upload` REST 端点，拿到 `fileUuid`
- 表单确认时，`fileUuid` 作为工具参数通过 MCP 传给 `create_bom_job` 工具
- 即：**文件走 REST 直传，元数据走 MCP**，两条通道各司其职

这与当前 `BomJobManage.vue` 的做法一致（先上传拿 UUID，再创建任务引用 UUID），
只是触发入口从独立页面移到了工作台表单组件中。

### 7.5 MCP Server 技术选型

bom-server 使用 AgentScope 内置的 MCP Server 支持暴露 Streamable-HTTP 端点。
AgentScope 2.0.5 已内置 MCP Server 能力，与项目的框架版本一致，无需引入额外依赖。

端点地址示例：`http://bom-server:8083/mcp`

admin 平台注册时：
- MCP 名称：`BOM 转换工具集`
- MCP 类型：`http`
- 配置：`{"url": "http://bom-server:8083/mcp"}`

## 8. 改造后效果

| 场景 | 改造前 | 改造后 |
|---|---|---|
| 换模型 | 改 `application.yml`，重新部署 | admin 页面换模型，立即生效 |
| 改 SOP 提示词 | 改 Java 代码，编译部署 | admin 页面编辑保存，立即生效 |
| 新增工具 | 写 Java + 改 Factory + 部署 | bom-server MCP 新增 → admin 刷新 → 勾选 |
| 调 maxIters | 改配置文件，重启 | admin 页面改高级参数 |
| 查看智能体能力 | 读代码 | admin 页面一目了然 |
| 用户体验 | 独立页面操作 | 智能体工作台对话式交互 |
| 任务管理 | 独立页面列表 | 对话即任务 + 列表总览 |
