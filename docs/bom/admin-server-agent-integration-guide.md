# BOM Agent 在 admin-server 侧的注册配置指南

> 分支：`feature/bom-agent-harness-refactor`
> 前置：Tasks 1-8 已完成（BOM MCP Server 7 个工具已暴露在 `bom-server:8083/bom/mcp`）

---

## 一、架构回顾

```
用户 ─ admin-web (工作台对话) ─→ admin-server
                                    │
                        AdminAgentInstanceFactory.build()
                                    │
                        ReActAgent (带 MCP toolkit)
                                    │
                        ┌───────────┴───────────┐
                        │  MCP Client (http)    │
                        └───────────┬───────────┘
                                    │
                        bom-server:8083/bom/mcp
                           (7 个 BOM 工具)
```

admin-server 侧的 Agent 完全由**数据库配置**驱动，`AdminAgentInstanceFactory` 读取
`ai_agent` + `ai_agent_mcp` + `ai_model_config` 等表的行，现场组装 `ReActAgent`。
不需要写任何 Java 代码，只需通过 admin UI 或直接插数据库行。

---

## 二、操作步骤

### Step 1：在 admin UI 创建 MCP 配置

进入 **AI 配置 → MCP 管理 → 新增**，填写：

| 字段 | 值 | 说明 |
|---|---|---|
| MCP 名称 | `bom-tools` | 展示名 |
| 类型 | `http` | Streamable HTTP（非 sse、非 stdio） |
| 连接配置 | 见下方 JSON | |
| 描述 | BOM 转换工具集（7 个工具） | |
| 状态 | 启用 | |

**连接配置 JSON**（MCP type = `http` 时的格式）：

```json
{
  "url": "http://${BOM_SERVER_HOST:127.0.0.1}:8083/bom/mcp"
}
```

> **生产环境**：把 `127.0.0.1` 替换为 bom-server 的内网地址或服务发现名。
> 如果 bom-server 和 admin-server 不在同一台机器上，需要在 admin-server 的
> `admin.mcp.security.allowed-hosts` 中加入 bom-server 的 host。

**如果走数据库直插**（等价 SQL）：

```sql
INSERT INTO ai_mcp (tenant_id, mcp_name, mcp_type, config, description, status)
VALUES (
  '默认租户ID',
  'bom-tools',
  'http',
  '{"url":"http://127.0.0.1:8083/bom/mcp"}',
  'BOM 转换工具集：文件解析、确定性匹配、AI 增强、审核工作簿生成',
  1
);
```

保存后，建议点击**连通性测试**按钮，确认 `bom-server` 可达且返回 7 个工具。

### Step 2：创建 BOM 转换智能体

进入 **AI 配置 → 智能体管理 → 新增**：

| 字段 | 值 | 说明 |
|---|---|---|
| 智能体名称 | `BOM 转换助手` | 展示名 |
| 智能体编码 | `bom-converter` | URL 路由用，只能 `[a-z0-9-]+` |
| 关联模型 | 选择已有的模型配置 | 推荐 qwen-max、gpt-4o 等指令跟随能力强的模型 |
| 能力 | `chat` | 纯对话即可，不需要 vibecoding/plan 等 |
| 图标 | `Document` / `FileText` | 按前端组件库选 |
| 状态 | 启用 | |
| 系统提示词 | 见 Step 3 | |

**高级参数**（建议填写）：

| 字段 | 推荐值 | 说明 |
|---|---|---|
| 最大迭代轮数 | `15` | BOM 流程步骤多（create→parse→match→enhance→review），10 轮可能不够 |
| 工具执行超时 | `300` | 确定性匹配/AI 增强可能较慢（秒） |
| 工具最大尝试 | `2` | 网络抖动时允许框架重试一次 |
| 上下文压缩触发 | `30` | 长任务型 agent，建议启用压缩 |
| 压缩保留消息数 | `10` | |

**等价 SQL**：

```sql
INSERT INTO ai_agent (
  tenant_id, agent_name, agent_code, model_id,
  system_prompt, capabilities, icon, status,
  max_iters, tool_timeout_seconds, tool_max_attempts,
  compress_trigger_msgs, compress_keep_msgs
) VALUES (
  '默认租户ID',
  'BOM 转换助手',
  'bom-converter',
  /* 替换为实际 model_id */ 1,
  /* 系统提示词见 Step 3 */ '...',
  'chat',
  'Document',
  1,
  15, 300, 2, 30, 10
);
```

### Step 3：配置系统提示词

在智能体的**系统提示词**字段中，粘贴 `docs/bom/sop-prompt.md` 的完整内容。
该文件即为从原 `BomSopPrompt.java` 归档的 SOP，核心要点：

1. **严格按步骤顺序执行**：create_bom_job → parse_bom_file → run_deterministic_match → run_ai_enhancement → generate_review_workbook
2. **分叉判断由工具返回值驱动**：parse 返回的 `autoConfirm` 决定是否暂停等待用户确认列映射
3. **禁止自行估算/推测**：所有数值判定均由工具内部确定性逻辑产出

> **Tips**：如果需要在提示词中增加 `create_bom_job` 和 `get_job_status` 的调用指引
> （原 SOP 假设 jobId 由外部传入），可在"执行流程"开头增加"步骤 0"：
>
> ```
> ### 步骤 0：创建 BOM 任务
> 当用户上传文件并告知客户编码、项目号后，调用 `create_bom_job` 创建任务。
> - 输入：fileUuid, customerCode, projectNo, bomType（默认 STANDARD）, dept（可选）
> - 返回：jobId（后续步骤均使用此 jobId）
>
> 任何步骤执行后，可调用 `get_job_status` 查询最新进度。
> 任务完成后，可调用 `get_job_results_summary` 获取匹配统计摘要。
> ```

### Step 4：绑定 MCP 到智能体

进入 **智能体详情 → MCP 绑定**，勾选 Step 1 创建的 `bom-tools`，保存。

**等价 SQL**：

```sql
-- 假设 ai_agent.id = {agent_id}，ai_mcp.id = {mcp_id}
INSERT INTO ai_agent_mcp (agent_id, mcp_id)
VALUES ({agent_id}, {mcp_id});
```

### Step 5：MCP 安全白名单（如需）

如果 bom-server 部署在**非公网地址**（如 `127.0.0.1`、`10.x.x.x`、`192.168.x.x`），
需要将其 host 加入 admin-server 的 MCP 安全白名单。

修改 `customer-admin-server` 的配置（环境变量或 `application.yml`）：

```yaml
admin:
  mcp:
    security:
      allowed-hosts: ${ADMIN_MCP_ALLOWED_HOSTS:127.0.0.1}
```

或环境变量：

```bash
ADMIN_MCP_ALLOWED_HOSTS=127.0.0.1,10.0.0.5
```

> `AdminMcpFactory` 使用 `McpSecurityPolicy` 做出站安全检查。
> 远程 MCP 默认只允许公网 host；本地/内网必须显式放行，否则连通性测试会报
> "指向内网/环回，已拦截"。

### Step 6：验证

1. **连通性测试**：在 MCP 管理页面点击 `bom-tools` 的测试按钮，应返回成功并列出 7 个工具：
   - `create_bom_job`
   - `parse_bom_file`
   - `run_deterministic_match`
   - `run_ai_enhancement`
   - `generate_review_workbook`
   - `get_job_status`
   - `get_job_results_summary`

2. **MCP 调试面板**（可选）：在调试面板中选择 `get_job_status`，输入一个已有的 `jobId`，
   验证工具可调用且返回正确结构。

3. **工作台对话**：进入工作台，选择 `BOM 转换助手`，发送如下消息：
   ```
   我需要转换一份 BOM 文件，客户编码 CUST001，项目号 PRJ-2026-001。
   文件 UUID 是 abc-123-def。
   ```
   Agent 应按 SOP 顺序依次调用 `create_bom_job` → `parse_bom_file` → ...

4. **BOM 任务列表**：回到 `BomJobManage` 页面，新创建的任务应包含 `sessionId` 字段，
   点击"查看对话"按钮可跳转到对应的工作台会话。

---

## 三、关键配置一览

### bom-server 侧

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `bom.mcp.enabled` | `true` | MCP Server 开关 |
| `bom.mcp.endpoint` | `/bom/mcp` | MCP 端点路径 |
| `server.port` | `8083` | bom-server 端口 |

### admin-server 侧

| 配置项 | 值 | 说明 |
|---|---|---|
| `admin.mcp.security.allowed-hosts` | 包含 bom-server host | 内网白名单 |
| `ai_agent.max_iters` | `15` | 推荐值 |
| `ai_agent.tool_timeout_seconds` | `300` | 匹配/增强可能较慢 |
| `ai_agent.capabilities` | `chat` | 纯对话，无需 vibecoding |

### 数据库表

| 表 | 作用 |
|---|---|
| `ai_mcp` | 存储 MCP 连接配置 |
| `ai_agent` | 存储智能体（含系统提示词、模型、能力、高级参数） |
| `ai_agent_mcp` | 智能体 ↔ MCP 多对多关联 |
| `ai_model_config` | 模型配置（apiKey 加密存储） |

---

## 四、架构流转详解

```
1. 用户在工作台发消息
   └─→ ChatService.chatStream("bom-converter", sessionId, text)
       └─→ AgentInstanceCache.getOrBuild("bom-converter")
           └─→ AdminAgentInstanceFactory.build("bom-converter")
               │
               ├── 读 ai_agent 表：获取 systemPrompt / modelId / capabilities / maxIters ...
               ├── 读 ai_model_config 表：buildModel() 构建 OpenAI 兼容 Model
               ├── 读 ai_agent_mcp 表 → ai_mcp 表：
               │   └── AdminMcpFactory.buildClient("bom-tools", "http", config)
               │       └── McpClientBuilder → McpClientWrapper → toolkit.registerMcpClient()
               │           → 自动发现 7 个工具注册进 Toolkit
               ├── ReActAgent.builder()
               │   .sysPrompt(SOP 提示词)
               │   .model(qwen-max)
               │   .toolkit(含 bom-tools 的 7 个 MCP 工具)
               │   .maxIters(15)
               │   .build()
               │
               └── 返回 ReActAgent 实例（缓存在 AgentInstanceCache）

2. Agent 推理循环
   └─→ 模型根据 SOP 决定调用 create_bom_job
       └─→ Toolkit 找到 MCP 工具 → McpClientWrapper.callTool()
           └─→ HTTP POST bom-server:8083/bom/mcp
               └─→ BomMcpServerConfig → BomToolDefinitions → BomJobCreationTool.execute()
                   └─→ 创建 BomJob，返回 jobId
   └─→ 模型接收结果，决定调用 parse_bom_file(jobId)
       └─→ ... 同上链路 ...
   └─→ ... 按 SOP 继续 ...
```

---

## 五、前端 TOOL_SUSPENDED 表单联动（已完成）

Tasks 6-7 已实现以下前端组件：

| 组件 | 触发条件 | 功能 |
|---|---|---|
| `BomJobCreationForm.vue` | TOOL_SUSPENDED + formType=`bom-job-creation` | 文件上传 + 客户/项目/BOM类型/部门表单 |
| `BomMappingEditor.vue` | TOOL_SUSPENDED + formType=`bom-mapping-editor` | 列映射确认（置信度、标准字段下拉、保存配置文件） |

> **注意**：当前这两个表单的 TOOL_SUSPENDED 触发机制需要 bom-server 侧的工具在返回时
> 携带 `formType` 标识。如果 7 个工具目前不返回 TOOL_SUSPENDED，这些表单暂时不会被触发——
> 这属于后续"工具内部集成 TOOL_SUSPENDED 机制"的工作。

---

## 六、常见问题

### Q1：连通性测试报 "指向内网/环回，已拦截"
bom-server 跑在 `127.0.0.1` 或内网 IP 上，admin-server 的 MCP 安全策略默认拒绝。
在 `admin.mcp.security.allowed-hosts` 中加入该 host。

### Q2：Agent 对话中工具调用超时
确定性匹配（调外部匹配服务 + 轮询等待）和 AI 增强（LLM 批量推理）可能较慢。
确保 `ai_agent.tool_timeout_seconds` 设为 `300`（5 分钟）或更大。

### Q3：Agent 在第 10 轮迭代后停下，没有完成所有步骤
默认 `maxIters=10`，BOM 完整流程可能需要 12-15 轮。调大 `ai_agent.max_iters`。

### Q4：缓存问题——修改了智能体配置但行为没变
`AgentInstanceCache` 按 `runtime_revision` 做修订校验。通过 admin UI 修改智能体时，
Service 层会自动调用 `agentMapper.bumpRuntimeRevision()`，下次请求自动重建实例。
如果是直接改数据库，需要手动递增 `ai_agent.runtime_revision` 或重启 admin-server。

### Q5：多 Pod 部署时某个 Pod 读到旧配置
`AgentInstanceCache.invalidate()` 在修改时原子递增数据库的 `runtime_revision`，
其它 Pod 下次读取时因修订号不一致会触发重建。不需要额外的缓存通知机制。

---

## 七、后续可选工作

| 项目 | 说明 | 优先级 |
|---|---|---|
| BOM MCP 鉴权 | 参考 `GitToolsConfiguration` 的 `McpAuthenticationFilter`，给 `/bom/mcp` 加 Bearer Token 校验 | P1（生产必须） |
| 工具 TOOL_SUSPENDED | 在 `parse_bom_file` 返回时携带 `formType=bom-mapping-editor`，触发前端列映射确认表单 | P1 |
| 文件上传闭环 | 在工作台对话中集成文件上传组件，上传后获取 `fileUuid` 传给 `create_bom_job` | P1 |
| 备用模型 | 在 `ai_agent_backup_model` 表中为 BOM agent 配置备用模型，主模型故障时自动切换 | P2 |
| 知识库绑定 | 如有 BOM 相关知识库（物料目录、历史匹配规则），可通过 `ai_agent_knowledge` 绑定 | P3 |
| 子智能体拆分 | 将"匹配"和"增强"拆为子智能体，capabilities 加 `subagent`，提高并发 | P3 |
