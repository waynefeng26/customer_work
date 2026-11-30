# BOM 转换 Agent 详细设计

文档编号：HET-BOM-AGENT-20261124-002  
版　　本：V3.2  
编 写 人：AI Agent  
编写日期：2026-11-24（V1.0）／2026-11-27（V2.0、V3.0）  
上游文档：《BOM 转换 Agent 可行性评估》V1.2（以下简称"可行性评估"）；《基于 customer_work 平台扩展智能审批与智能报价 Agent 可行性评估报告》（以下简称"平台评估"）  
文档定位：BOM 转换 Agent 服务（`customer-bom-server`，Java/Spring Boot）的模块划分、数据库设计、处理规则、LLM 节点、接口、**与 customer_work 平台的原生集成方案**

### 修订记录

| 版本 | 日期 | 修订内容 |
|------|------|---------|
| V1.0 | 2026-11-24 | 初稿 |
| V2.0 | 2026-11-27 | 结合《平台评估》报告优化：① 新增与 customer_work 平台的集成策略（1.5、2.4、11 章），复用 admin 控制面的 Agent 资产管理、发布治理、评测门禁、多租户隔离与成本计量，BOM Agent 以 `customer-work-starter` 注册为平台内 Agent 实体而非完全独立部署；② 鉴权改为对接 admin SSO 或 Sa-Token，不另建用户体系；③ 新增 Prompt 版本发布门禁与灰度机制（6.1 节增强）；④ 新增运行时健康检查与装配验证（新增 11.3 节），回应平台评估中"装配正确性缺乏运行时验证"的风险；⑤ 增加多租户支持说明（新增 1.5.3 节）；⑥ 强化"确定性数值必须由确定性工具产出"原则（1.2 节增强），审核环节借鉴平台 HITL 闭环设计；⑦ 新增成本归集与预算管控章节（11.4 节）；⑧ 优化评估章节，接入平台 EvalOps 能力 |
| V3.0 | 2026-11-27 | **技术栈对齐 customer_work**：① 总体设计（第 2 章）完整重写——技术栈从 Python/FastAPI/PostgreSQL/SQLAlchemy 转为 Java 17/Spring Boot/MySQL/MyBatis-Plus，直接依赖 `customer-work-starter` 实现原生级平台集成而非松散 API 挂接；② 新增 `customer-bom-server` Maven 模块设计（2.3 模块依赖、2.5 代码结构），与 `customer-work-app-server` 平级；③ 新增双数据源与物料镜像策略（2.6 节），通过夜间 ETL 将上游 PostgreSQL 物料数据同步至 MySQL 镜像表，消除跨库 JOIN；④ 新增 starter 能力复用清单（2.8 节），逐项列出 11 项 starter 能力的使用方式；⑤ 更新 1.5 节鉴权方案（原生 Sa-Token 注解替代 Python 读 Redis）和多租户方案（MyBatis-Plus `TenantLineInnerInterceptor` 替代 SQLAlchemy Session 事件）。**注**：下游章节（5~9 章）的 Python/PostgreSQL 引用需后续逐章对齐 |
| V3.1 | 2026-11-27 | **L4 判定独立为物料智能分类 Agent**：① L4 分类+参数抽取+候选裁决提取为独立的 `MaterialClassifier`（`customer-work-starter` 的 `capability/materialintel/` 包），BOM Agent 改为调用方而非自建（6.4、6.5、7.8 节更新）；② 引入 Jev（TypeSafe System One）替代 L4 分类/非元器件检测/候选裁决的 LLM 调用，仅参数抽取和列映射保留 LLM；③ 更新代码结构（2.5 节）和 starter 复用清单（2.8 节）；④ 完整设计见 `物料智能分类Agent设计.md` |
| V3.2 | 2026-11-28 | **架构修正——Agent 是编排器，不是匹配引擎**：确认"BOM 匹配服务"指的是**现有 SpringBoot（JeecgBoot）应用**，已经通过 REST API 提供完整的确定性处理能力（文件解析、模板列映射、合并拆分、第 1~3 级匹配、筛选、主替料、早期 BOM 写入）。`customer-bom-server` 的角色是**编排器**——通过 REST API 调用现有服务完成确定性匹配，自己只负责 AI 增强层（Level 0 历史复用、Level 4 参数匹配、AI 列映射推断、MPN 归一化增强、交叉校验、风险分级、审核工作簿）。① 重写 §2.1（集成定位）、§2.2（部署架构）、§2.5（代码结构），移除自建匹配引擎描述，新增现有服务 API Client 和 AI 增强层；② 重写 §2.6（双数据源），取消物料大规模镜像方案，Agent 侧仅保留 L4 参数匹配所需的少量物料数据；③ §2.7 新增与现有 SpringBoot BOM 匹配服务的交互关系；④ 新增 §2.9（现有服务 API 契约草案）——定义 Agent 调用现有服务的接口协议（待与业务方联合设计） |

---

## 一、范围与约定

### 1.1 范围

本设计覆盖可行性评估第三章架构中的"BOM 转换 Agent 服务"，包括：

- Agent 编排层（任务状态机、任务队列、LLM 网关、2 个 LLM 节点 + MaterialClassifier/Jev）
- BOM 匹配服务（解析、行整理、第 0~4 级匹配、筛选、主替料、校验闸门、风险分级）
- 审核工作簿的生成与回收、历史沉淀
- 面向 Web 页面的 REST 接口
- `bom_agent` schema 的表结构与离线数据任务
- **与 customer_work 平台的集成方案**（鉴权、Agent 资产管理、发布治理、评测门禁、成本计量、多租户）

不在本设计范围：Web 页面的视觉设计、MySQL → PostgreSQL 迁移脚本、SpringBoot 回写接口的实现（只定义调用约定）。

### 1.2 现有规则的继承原则

确定性规则（合并拆分、三条匹配途径、客户规则类型、筛选、主替料）**以现有 SpringBoot 实现为准**，来源为 `BOM转换实现说明.html`。本服务在这些环节上与现有系统结果一致，阶段一用回归对比验证（见第十二章）。新增能力（历史复用、MPN 归一化、参数匹配、交叉校验、风险分级）在此基础上叠加。

**确定性数值必须由确定性工具产出**（来自平台评估核心原则）：匹配结果料号、筛选判定、主替料排序、风险分级等级——所有影响最终输出的数值与判定均由服务端规则代码产出，LLM 只承担"理解结构"与"抽取参数"的角色，不做数值计算或匹配判定。这一原则与平台评估中"报价金额必须来自确定性计价工具，禁止由模型推算或估算"的要求一脉相承。LLM 输出的任何结果都必须经过校验闸门（见 7.10 节），闸门不通过即拒绝——模型能力不足时，表现为"需人工审核"的行变多，而不是输出错误料号。

### 1.3 表与字段命名约定

| 约定 | 说明 |
|------|------|
| 物料库 | 使用 `public.material_master`（与 `bm_plm_item` 同源）。字段对应：`item_number` → `material_code`，`item_name` → `material_name`，`mfg_name` → `manufacturer_name`，`status`、`mpn`、`loa_identification` 同名 |
| BOM 业务表 | 迁移后位于 `bom` schema，字段名与 MySQL 保持一致，Agent 只读 |
| Agent 自有表 | 位于 `bom_agent` schema，本服务读写；表名前缀 `bom_` |
| 主键 | `bigint` 自增（`generated always as identity`）；对外暴露的任务 ID 使用 `uuid` |
| 时间 | `timestamptz`，UTC 存储 |

### 1.4 从现有实现确认的规则（关闭可行性评估附录 C 第 1 条）

| 规则 | 现有实现 | 本服务取值来源 |
|------|---------|---------------|
| 部门（事业部）料号段 | 汽车电子只保留 `20` 开头料号，传统家电只保留 `10` 开头 | 任务参数 `dept`，前缀映射放配置 |
| 客供料 | `1030`、`2030` 开头的料号视为客供料 | 任务参数 `exclude_customer_supply`，前缀列表放配置 |
| 客户专料 | `loa_identification` 不是"否"的料去掉，空值按"否" | 任务参数 `exclude_loa` |
| 物料状态 | 上传时多选，默认 CA、AP | 任务参数 `material_status`，默认 AP、CA；可选 YF、NA |
| AVL 品牌一致 | 通过 AVL 找到的料，物料库制造商须与 AVL 制造商一致 | 任务参数 `aml_match_brand` |
| 关键料厂家一致 | 物料等级为 A、B、CCRTL 的行，公司料制造商须与客户制造商一致（直接相同或经制造商名称映射后相同） | 固定规则，等级列表放配置 |
| 强制匹配 AML | 该行只走 AVL 途径，且制造商须与 AVL 一致 | 行字段 `match_aml` |
| 客户规则类型 | 默认型客户：有所属集团时可用同集团所有客户的"默认"映射/AVL；无集团只用自己的"默认"记录。特殊型客户：只用自己名下的"特殊"记录 | `bom.het_customer_info.rule_type`、`group_abbreviation` |
| AVL 型号查不到 | 仍写入早期 BOM，带 AVL 的 MPN 和制造商，公司料号为空；物料等级 A、B、CCRTL 的行除外 | 固定规则 |
| 去重 | 位号和制造商物料编码都相同的行里，同一公司料号只留一条，优先保留来自 AVL 的 | 固定规则 |

### 1.5 与 customer_work 平台的集成策略（V2.0 新增）

平台评估报告明确指出：customer_work 已把可复用的 Agent 能力沉淀在 `customer-work-starter` 模块，控制面（模型、Agent、MCP、技能、渠道、评测、发布、账单）与运行面已经分离——这正是"再做一个 Agent"时最需要复用而最难自建的部分。BOM 转换 Agent 应**复用 admin 的资产化发布治理，作为编排器调用现有 SpringBoot BOM 匹配服务完成确定性处理，自建 AI 增强层**。

#### 1.5.1 集成边界

| 层次 | 复用 customer_work 平台 | BOM Agent 自建 |
|------|------------------------|---------------|
| **Agent 资产管理** | BOM Agent 在 admin 中注册为 `AiAgent` 实体（`agent_code = 'bom_conversion'`），获得草稿、发布、灰度、回滚、版本快照等全套资产生命周期管理 | 业务参数（客户/事业部/筛选条件等）由 BOM 自有配置表管理 |
| **Prompt 与模型管理** | V3.1 后仅 2 个 LLM 节点（列映射、风险说明）的 Prompt 版本、模型绑定与路由策略通过 admin 配置，变更走发布门禁（评测集回归 → maker-checker 双人复核 → 灰度 → 全量）；L4 分类与裁决已由 MaterialClassifier (Jev) 承担 | Prompt 文件以 `resources/prompts/<node>/v<N>.md` 存储，admin 只管"哪个版本生效" |
| **鉴权与用户体系** | Web 页面对接 admin SSO（Sa-Token），复用 `sys_user` 用户体系与角色权限；API 鉴权走 admin 签发的 JWT Token 或 API Key | BOM 特有权限码（`bom:create`、`bom:review`、`bom:admin`）注册到 `sys_permission` |
| **多租户** | 复用 admin 的 `tenant_id` 行级隔离机制；`bom_agent` schema 的业务表带 `tenant_id` 列，查询自动追加租户过滤 | 物料库（`public` schema）与业务副本（`bom` schema）为跨租户共享数据，走白名单豁免 |
| **成本计量** | LLM + Jev 调用的计量接入平台 FinOps（`AgentCallTimingMiddleware` 的逐调用计量 → 日账单对账），复用租户配额与主体速率限流；V3.1 后 Jev 替代大部分 LLM 调用，成本降低约 78% | 本地 `bom_llm_call` 表保留详细调用记录（含 Jev 调用），作为对账辅助与排查依据 |
| **评测** | Prompt/模型变更前的回归评测走平台 EvalOps（评测集管理、在线实验、评测门禁），评测结果关联发布决策 | BOM 特有的评测集（历史 BOM 对照）与指标定义（绿色行准确率、风险识别召回率等）由 BOM 侧维护 |
| **审核（HITL）** | 借鉴平台已有的"AI 提议 → 人工授权 → 确定性执行 → 全程可审计"闭环模式，审核工作簿的签名、篡改检测、审核决策幂等 | 审核工作簿的 Excel 生成与回收、逐行校验为 BOM 自建 |
| **确定性匹配** | 文件解析、模板列映射、合并拆分、第 1~3 级匹配（编码映射/MPN/AVL）、筛选、主替料、早期 BOM 写入——全部由**现有 SpringBoot BOM 匹配服务**提供，Agent 通过 REST API 调用（详见 §2.9） | AI 增强层自建：第 0 级历史复用、第 4 级参数匹配（调用 MaterialClassifier）、AI 列映射推断（LLM）、MPN 归一化增强、交叉校验、风险分级、审核工作簿生成/回收 |
| **可观测性** | 指标接入平台 Prometheus（`bom_agent_*` 命名空间），告警走平台 SLO 框架 | BOM 自有的业务指标（匹配率、各级命中分布、任务耗时 P50/P99） |

#### 1.5.2 鉴权方案

BOM Agent（`customer-bom-server`）不另建用户体系，**原生集成 Sa-Token**（与 `customer-admin-server` 完全一致的方式）：

1. **共享登录态**：`customer-bom-server` 与 admin 共用同一 Redis 实例，Sa-Token 配置（`tokenName`、`tokenStyle`、`isShare`）保持一致。用户在 admin 前端登录后，访问 BOM 页面时浏览器自动携带 Sa-Token，BOM 服务端通过 `StpUtil` 直接校验，无需二次登录；
2. **BOM 前端页面**以路由模块嵌入 `customer-admin-web`，共享 Element Plus 组件库与登录态；
3. **权限控制**：Sa-Token 注解（`@SaCheckPermission`）+ admin 已有的 `StpInterfaceImpl` 权限查询：
   - `bom:create` — 创建转换任务、上传文件；
   - `bom:review` — 下载/上传审核工作簿；
   - `bom:admin` — 查看全部任务、L4 策略维护、Token 用量统计；
   - 管理面角色（如 `bom_admin`）在 admin 后台分配；权限码注册到 `sys_permission`；
4. **API Key 访问**（可选）：外部系统/脚本通过 admin 签发的 API Key 访问 BOM API，Key 以 `keyId + SHA-256 hash` 形态存储，不回显明文；
5. **租户上下文注入**：复用 starter 的 `TenantContext`（ThreadLocal + Reactor 自动传播），登录校验后由 Sa-Token 扩展属性读取 `tenantId` 并注入，异步线程/调度任务中显式 `TenantContext.runWith`。

#### 1.5.3 多租户支持

BOM Agent 的多租户策略与 admin 完全一致，直接复用 MyBatis-Plus `TenantLineInnerInterceptor`：

| 表类型 | 租户策略 | 说明 |
|--------|---------|------|
| `bom_job` 等业务表 | 按 `tenant_id` 隔离 | 每张业务表带 `tenant_id` 列，`TenantLineInnerInterceptor` 自动追加过滤 |
| `bom_l4_match_profile` 等配置表 | 全局共享 | 参数匹配策略是物料域知识，不按租户隔离；加入 `TENANT_IGNORED_TABLES` |
| `bom_column_profile` | 按 `tenant_id` 隔离 | 客户列映射模板属于租户资产 |
| `bom_match_history` | 按 `tenant_id` 隔离 | 审核沉淀按租户分开 |
| 物料镜像表（`bom_material_*`） | 跨租户共享 | 物料主数据全平台一份；加入 `TENANT_IGNORED_TABLES` |

实现要点：
- BOM 服务共用 starter 已有的 `TenantLineInnerInterceptor` Bean，不重新注册；
- 有意的跨租户查询走 `CrossTenantOperations`（与 admin 同一模式），不靠"给上下文塞特殊值"；
- 新增业务表一律带 `tenant_id`，不往忽略清单里加（清单越短越安全）；
- 夜间批量同步任务以 `CrossTenantOperations` 执行，物料镜像表不参与租户过滤。

#### 1.5.4 Agent 实体注册

BOM 转换 Agent 在 admin 中注册为 `AiAgent` 实体，获得资产生命周期管理（草稿、发布、灰度、回滚、版本快照）：

```json
{
  "agent_code": "bom_conversion",
  "agent_name": "BOM 转换 Agent",
  "agent_type": "WORKFLOW",
  "capabilities": {
    "file_parsing": true,
    "column_mapping": true,
    "deterministic_matching": true,
    "param_matching": true,
    "review_generation": true
  },
  "llm_nodes": ["COLUMN_MAPPING", "L4_PARAM", "ADJUDICATE", "EXPLAIN"],
  "prompt_versions": {},
  "model_bindings": {},
  "runtime_endpoint": "http://customer-bom-server:8083",
  "health_endpoint": "http://customer-bom-server:8083/actuator/health"
}
```

admin 侧通过 `runtime_endpoint` 探活与下发配置变更；BOM 服务在启动时通过 `ApplicationReadyEvent` 向 admin 注册，收到 Nacos 配置变更回调后原子替换生效版本（与 `customer-work-app-server` 同一模式）。

---

## 二、总体设计

> **V3.0 变更说明**：本章根据 customer_work 实际技术栈（Java 17 / Spring Boot / MySQL / MyBatis-Plus / Sa-Token / Flyway）与《平台评估》报告的建议完全重写。核心决策：**BOM 转换 Agent 以 Java Spring Boot 模块实现，直接依赖 `customer-work-starter`，实现原生级平台集成**，不再以独立 Python 服务方式松散挂接。

### 2.1 集成定位

平台评估报告给出的正确姿势是三段式——"复用 starter 的 Agent 基础设施，复用 admin 的资产化发布治理，自建新业务域的匹配引擎与确定性计算"。据此：

| 层次 | 策略 | 具体复用/自建内容 |
|------|------|------------------|
| **平台基础设施层（复用）** | 直接依赖 `customer-work-starter` | Sa-Token 鉴权、`TenantLineInnerInterceptor` 多租户、`ChatModelFactory` 模型构建与路由、`AgentCallTimingMiddleware` Token 计量、`TenantQuotaGuard` 配额保护、`AttachmentFileStorage` MinIO 文件存储、Store SPI 持久化模式、`WindowCounter` 分布式限流 |
| **控制面层（复用）** | 通过 admin API 或跨库门面 | Agent 资产管理（`AiAgent` 实体的草稿/发布/灰度/回滚/版本快照）、EvalOps（评测集/在线实验/发布门禁）、FinOps（日账单/成本归集/预算告警）、可观测（Prometheus + SLO + 审计）、角色权限分配 |
| **确定性匹配层（调用现有服务）** | 通过 REST API 调用现有 SpringBoot BOM 匹配服务 | 文件解析（Excel/CSV）、模板列映射、行整理（合并/拆分/算用量）、第 1~3 级确定性匹配（编码映射/MPN/AVL）、筛选排序、主替料分配、早期 BOM 写入 |
| **格式转换层（自建）** | `customer-bom-server` → `convert/` 包 | ★ **V3.3 新增**：客户原始 Excel → 标准模板格式转换（因匹配服务仅支持 1 个固定模板）；含列头解析、AI/历史映射推断、标准 Excel 生成 |
| **AI 增强层（自建）** | `customer-bom-server` → `enhance/` 包 | 第 0 级历史复用、第 4 级参数匹配（MaterialClassifier/Jev）、AI 列映射推断（LLM）、MPN 归一化增强、交叉校验、风险分级、审核工作簿生成与回收 |

> **为什么不用 Python？** 评估报告前提："团队栈为 Java 与 Spring Boot"。starter 是 Java 库，`TenantLineInnerInterceptor`、`AgentGovernanceAssembler`、Sa-Token 注解鉴权、Flyway 迁移管理等核心能力只有 Java 进程能原生获得。用 Python 仅能通过"读 Redis + 调 API"间接对接，无法获得编译期安全与运行时中间件自动织入，本质上是**松散集成**而非**原生复用**。BOM 处理的数据密集操作（Excel 读写、批量 SQL）在 Java 生态有成熟方案（Apache POI、MyBatis 批量操作），不构成选型壁垒。

### 2.2 部署架构

> **V3.2 重写**：确认"BOM 匹配服务"指**现有 SpringBoot（JeecgBoot）应用**，已通过 REST API 提供确定性处理全流程。`customer-bom-server` 是编排器，不自建匹配引擎。

```
┌───────────────────────────────────────────────────────────────────────────────────────┐
│                        customer_work 集群                                             │
│                                                                                       │
│  ┌──────────────────────────┐  ┌──────────────────────────────────────────┐            │
│  │ customer-admin-server    │  │ customer-bom-server（新增，BOM Agent）    │            │
│  │ (Spring Boot, :8082)     │  │ (Spring Boot, :8083)                     │            │
│  │ 控制面：                  │  │ 编排器角色：                              │            │
│  │ · Agent 资产/发布/灰度    │  │ · REST API + Sa-Token 鉴权               │            │
│  │ · EvalOps / FinOps       │◄►│ · 任务调度（线程池 + DB 任务队列）         │            │
│  │ · 角色权限/租户管理       │  │ · ★ 格式转换(convert/)：Excel→标准模板   │            │
│  │ · 配置下发（Nacos）       │  │ · ★ 调用现有BOM服务API（Level 1~3）      │            │
│  └────────┬─────────────────┘  │ · ★ 自建AI增强(enhance/)：L0/L4/MPN     │            │
│           │                    │ · LLM 节点（复用 starter 模型层）         │            │
│           │                    │ · 审核工作簿 / 风险分级                    │            │
│           │                    └────────┬─────────────────────────────────┘            │
│           │                             │                                              │
│           │                   REST API  │（已有接口，见 §2.9）                            │
│           │                             ▼                                              │
│           │   ┌─────────────────────────────────────────────────┐                      │
│           │   │ 现有 SpringBoot BOM 匹配服务（JeecgBoot）        │                      │
│           │   │ （已有应用，确定性处理全流程）                     │                      │
│           │   │ · 文件解析 + 模板列映射                          │                      │
│           │   │ · 合并/拆分/算用量                               │                      │
│           │   │ · 第 1~3 级匹配（编码映射/MPN/AVL）              │                      │
│           │   │ · 筛选 + 主替料分配                              │                      │
│           │   │ · 早期 BOM 写入                                 │                      │
│           │   │ · 自有数据库（MySQL，物料/AVL/客户/映射）         │                      │
│           │   └─────────────────────────────────────────────────┘                      │
│           │                                                                            │
│  ┌────────┴──────────────────────────────────────────────────────────────┐              │
│  │ customer-admin-web（Vue3 + Element Plus, :5174）                       │              │
│  │ · 原有 admin 页面                                                      │              │
│  │ · 新增 BOM 管理页面（/bom/*）：任务列表/列映射/匹配结果/审核/统计        │              │
│  └───────────────────────────────────────────────────────────────────────┘              │
│                                                                                       │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────┐                        │
│  │ MySQL            │  │ Redis           │  │ MinIO           │                        │
│  │ · customer_admin │  │ · Sa-Token 会话 │  │ · 上传 Excel     │                        │
│  │ · customer_bom   │  │ · 分布式锁      │  │ · 审核工作簿     │                        │
│  │   (Agent自有库)  │  │ · 限流计数      │  │ · 最终输出       │                        │
│  └─────────────────┘  └─────────────────┘  └─────────────────┘                        │
└───────────────────────────────────────────────────────────────────────────────────────┘
                                                     │
                                                     │ HTTPS
                                                     ▼
                                           ┌──────────────────┐
                                           │ 外部 LLM 服务     │
                                           │ （OpenAI 兼容）   │
                                           └──────────────────┘
```

**关键部署决策说明**：

1. **`customer-bom-server` 是编排器（Orchestrator）**——不自建匹配引擎，通过 REST API 调用现有 SpringBoot BOM 匹配服务完成确定性处理（文件解析、Level 1~3 匹配等），自己只负责 AI 增强层（Level 0 历史、Level 4 参数、AI 列映射、MPN 增强、风险分级、审核工作簿）和任务编排。独立 Spring Boot 进程，可独立 HPA、独立发布；
2. **现有 SpringBoot BOM 匹配服务是确定性处理的权威实现**——文件解析、模板列映射、合并拆分、第 1~3 级匹配、筛选、主替料、早期 BOM 写入等确定性逻辑已经在现有服务中实现并经过生产验证。BOM Agent **不重新实现**这些逻辑，而是通过 REST API 调用（接口契约见 §2.9，待与业务方联合设计）；
3. **前端统一在 `customer-admin-web`**——BOM 页面以 Vue Router 子路由方式加入，不新建前端项目。admin 的菜单、鉴权、租户切换自动获得，用户不感知是"另一个系统"；
4. **MySQL `customer_bom` 新建库**——Agent 自有表（任务编排/审核/历史/L4 配置/LLM 记录）归属独立库，Flyway 独立管理。**不包含物料镜像表**——确定性匹配所需的物料数据全部在现有服务侧管理；
5. **与 `customer-work-app-server` 平级**——`customer-bom-server` 在 customer_work 生态中的位置与 `customer-work-app-server`（客服运行面）相同：都依赖 `customer-work-starter`，都由 admin 控制面管理，都独立部署；
6. **L4 参数匹配的物料数据访问**——Level 4 参数匹配需要访问物料分类属性数据。方案待定：(a) 现有服务扩展 API 提供参数查询（Agent 只提交分类+参数，服务返回候选），或 (b) Agent 侧少量镜像 L4 所需的物料属性表。倾向方案 (a)，可减少数据同步复杂度。

### 2.3 模块依赖

```
customer-work-starter          （已有）可复用 Agent 基础设施
        ▲
        │ Maven 依赖
        │
customer-bom-server            （新增）BOM 转换 Agent 运行面
        │
        ├─→ customer-admin-server   通过 HTTP API / 跨库门面交互（非 Maven 依赖）
        └─→ customer-admin-web      前端路由模块（npm workspace 或独立包）
```

`customer-bom-server` 的 `pom.xml` 核心依赖：

```xml
<dependencies>
    <!-- 平台基础设施：Sa-Token/多租户/模型/中间件/Store SPI/MinIO -->
    <dependency>
        <groupId>com.het.customerwork</groupId>
        <artifactId>customer-work-starter</artifactId>
    </dependency>
    <!-- Web -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <!-- 数据库 -->
    <dependency>
        <groupId>com.baomidou</groupId>
        <artifactId>mybatis-plus-spring-boot3-starter</artifactId>
    </dependency>
    <dependency>
        <groupId>com.mysql</groupId>
        <artifactId>mysql-connector-j</artifactId>
    </dependency>
    <!-- Excel -->
    <dependency>
        <groupId>org.apache.poi</groupId>
        <artifactId>poi-ooxml</artifactId>
    </dependency>
    <!-- LLM（通过 starter 已有的 OpenAI 兼容层） -->
    <!-- 调度 -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-quartz</artifactId>
    </dependency>
</dependencies>
```

### 2.4 技术选型

| 项 | 选型 | 理由 |
|----|------|------|
| 语言 / Web | Java 17、Spring Boot 3.x、Spring MVC | 与 customer_work 全栈一致，原生复用 starter |
| 数据库 | MySQL 8.0（`customer_bom` 库） | 与 admin 同技术栈；匹配引擎的批量 SQL 在单库内执行 |
| ORM / SQL | MyBatis-Plus（CRUD）+ 手写 SQL（复杂匹配/批量操作，放 Mapper XML） | 与 admin 一致；匹配 SQL 复杂度高，手写更可控 |
| 迁移 | Flyway（仅管 `customer_bom` 库） | 与 admin 同一迁移体系；不触碰上游物料库 |
| 任务调度 | MySQL 表 + `FOR UPDATE SKIP LOCKED` + `@Scheduled` | MySQL 8.0 支持 `SKIP LOCKED`；不额外引入 MQ 中间件 |
| Excel | Apache POI（xlsx 读写）+ 老版 POI HSSF（xls 读） | Java 生态最成熟的 Excel 库 |
| LLM 调用 | 通过 starter 的 `ChatModelFactory` 构建模型实例 | 复用模型管理（路由/备份/超时/重试/Token 计量/成本归集） |
| 鉴权 | Sa-Token（原生集成，`@SaCheckPermission`） | 与 admin 完全一致，编译期安全 |
| 多租户 | MyBatis-Plus `TenantLineInnerInterceptor` | 与 admin 完全一致，自动 SQL 改写 |
| 文件存储 | MinIO（通过 starter 的 `AttachmentFileStorage` SPI） | 与 admin 共用 MinIO 实例 |
| 缓存/锁 | Redis（与 admin 共用） | Sa-Token 会话、分布式锁（`SessionLock` SPI）、限流计数 |
| 指标 | Micrometer + Prometheus（`bom_agent_*` 命名空间） | 接入平台 Prometheus，复用 SLO 告警框架 |
| 物料同步 | Spring Batch 或自建 ETL（读 PostgreSQL → 写 MySQL） | 夜间增量同步物料主数据到镜像表 |
| 前端 | Vue3 + Element Plus（嵌入 `customer-admin-web`） | 与 admin 同一前端项目，共享组件库/路由/鉴权 |
| 部署 | Docker 镜像；Compose（开发）/ K8s（生产） | 与 admin 同集群部署，共用 Redis/MinIO/MySQL |

### 2.5 代码结构

> **V3.3 重写**：移除自建匹配引擎，新增现有服务 API Client（`client/`）、**格式转换层**（`convert/`）和 AI 增强层（`enhance/`）。
> V3.3 变更：`client/dto/` 对齐真实接口（`CreateBomRequest`、`BomStatusResponse`、`EarlyBomQuery`、`EarlyBomPageResponse`），删除假设性 DTO；新增 `convert/` 包负责客户 Excel → 标准模板格式转换。

```
customer-bom-server/
├─ pom.xml
├─ src/main/java/com/richard/fyoung/bom/
│  ├─ BomAgentApplication.java           # @SpringBootApplication
│  ├─ config/
│  │  ├─ BomDataSourceConfig.java        # customer_bom 库 DataSource + MyBatis 配置
│  │  ├─ BomSecurityConfig.java          # Sa-Token 路由规则、BOM 权限码注册
│  │  ├─ BomTenantConfig.java            # 租户忽略表清单、跨租户操作白名单
│  │  ├─ BomProperties.java             # @ConfigurationProperties(prefix = "bom") + transformTemplateId
│  │  └─ BomServiceClientConfig.java     # 现有 BOM 匹配服务 RestTemplate Bean
│  ├─ api/                               # Agent 对外 REST Controller
│  │  ├─ JobController.java              # 任务 CRUD、状态查询
│  │  ├─ MappingController.java          # 列映射确认（含 AI 推断触发）
│  │  ├─ ReviewController.java           # 审核工作簿下载/回收
│  │  └─ AdminController.java            # L4 策略维护、统计看板
│  ├─ client/                            # ★ 现有 BOM 匹配服务 API Client（V3.3 对齐真实接口）
│  │  ├─ BomServiceClient.java           # REST 调用封装（createCustomerBom / getConvertStatus / getEarlyBomList / supplement / write）
│  │  ├─ dto/                            # 对齐真实接口的请求/响应 DTO
│  │  │  ├─ CreateBomRequest.java        # POST /bmcustomerbom/bmCustomerBom/add 入参（对齐 BmCustomerBom）
│  │  │  ├─ BomStatusResponse.java       # GET /bmcustomerbom/.../queryById 返回（transformHrtBom 状态）
│  │  │  ├─ EarlyBomQuery.java           # GET /bom/bmHetEarlyBom/list 查询参数
│  │  │  ├─ EarlyBomPageResponse.java    # 匹配结果分页（嵌套 EarlyBomRow，对齐 BmHetEarlyBom）
│  │  │  └─ SupplementRequest.java       # Agent 补充匹配结果
│  │  └─ BomServiceMcpWrapper.java       # 可选：将 REST Client 封装为 MCP 工具
│  ├─ convert/                           # ★ 格式转换层（V3.3 新增，Agent 核心增值）
│  │  ├─ ExcelConvertService.java        # 接口：parseHeaders / inferColumnMapping / convert
│  │  ├─ ExcelParseResult.java           # DTO：sheet 信息、候选表头行
│  │  ├─ ColumnMappingResult.java        # DTO：映射关系、来源（PROFILE/AI/MANUAL）、签名
│  │  └─ impl/
│  │     └─ ExcelConvertServiceImpl.java # POI 实现：列头识别 + AI/历史模板映射 + Excel 生成
│  ├─ domain/                            # Agent 领域模型
│  │  ├─ entity/                         # MyBatis-Plus 贫血 DO
│  │  ├─ enums/                          # JobState / MatchLevel / RiskGrade 等枚举
│  │  └─ dto/                            # Agent 请求/响应 DTO
│  ├─ pipeline/                          # 任务编排
│  │  ├─ BomJobStateMachine.java         # 状态机定义与步骤分发
│  │  ├─ BomTaskQueue.java               # FOR UPDATE SKIP LOCKED 任务队列
│  │  └─ BomWorkerScheduler.java         # @Scheduled 领取与执行
│  ├─ enhance/                           # ★ AI 增强层（V3.2 新增，Agent 自建的新增能力）
│  │  ├─ Level0HistoryMatcher.java       # 第 0 级：历史确认复用
│  │  ├─ Level4ParamMatcher.java         # 第 4 级：调用 starter MaterialClassifier（Jev 分类 + 参数抽取 + 候选查询）
│  │  ├─ MpnNormEnhancer.java            # MPN 归一化增强（后缀规则 + 欧亚转换增强）
│  │  ├─ CrossValidator.java             # 交叉校验
│  │  └─ RiskGrader.java                 # 风险分级
│  ├─ review/                            # 审核工作簿（Agent 新增能力）
│  │  ├─ ReviewWorkbookExporter.java     # 生成审核 Excel（Apache POI）
│  │  ├─ ReviewWorkbookImporter.java     # 回收审核 Excel + 签名校验
│  │  └─ ReviewSettler.java              # 审核结果落库 + 历史沉淀
│  ├─ llm/                               # LLM 节点（V3.1：L4 分类与裁决已移至 starter MaterialClassifier）
│  │  ├─ BomModelGateway.java            # 通过 starter ChatModelFactory 构建，并发控制/重试
│  │  ├─ ColumnMappingNode.java          # 节点一：列映射推断（保留 LLM，非标模板时使用）
│  │  └─ ExplainNode.java                # 节点四：风险说明（默认关闭，保留 LLM）
│  ├─ mapper/                            # MyBatis Mapper 接口（仅 Agent 自有表）
│  └─ platform/                          # 平台集成
│     ├─ AgentRegistrar.java             # 启动时向 admin 注册 Agent 实体
│     ├─ ConfigChangeListener.java       # Nacos 配置变更回调
│     └─ CostReporter.java              # Token 用量上报 admin FinOps
├─ src/main/resources/
│  ├─ application.yml                    # 端口/数据源/Redis/MinIO/Nacos/现有服务地址
│  ├─ application-dev.yml
│  ├─ application-prod.yml
│  ├─ db/migration/                      # Flyway 迁移脚本（customer_bom 库，仅 Agent 自有表）
│  │  └─ V1__init_agent_tables.sql       # Agent 自有表（任务编排/审核/历史/L4配置/LLM记录）
│  ├─ mapper/                            # MyBatis XML（Agent 自有表的复杂查询）
│  │  ├─ HistoryMatchMapper.xml          # 第 0 级历史匹配查询
│  │  └─ ReviewMapper.xml                # 审核工作簿相关查询
│  └─ prompts/                           # LLM Prompt 模板（V3.1：l4_param 和 adjudicate 移至 starter）
│     ├─ column_mapping/v1.md
│     └─ explain/v1.md
├─ src/test/java/
│  ├─ client/                            # 现有服务 Client 集成测试（Mock / WireMock）
│  ├─ enhance/                           # AI 增强层单测
│  ├─ pipeline/                          # 状态机测试
│  └─ eval/                              # 评测集回归
└─ docker/
   ├─ Dockerfile
   └─ docker-compose.dev.yml             # 本地开发：MySQL + Redis + MinIO
```

**V3.2 变更说明（代码结构）**：

| 变更 | 说明 |
|------|------|
| ❌ 移除 `parsing/` | 文件解析由现有 SpringBoot BOM 匹配服务完成，Agent 通过 API 调用 |
| ❌ 移除 `normalize/` | 行整理（合并/拆分/算用量/MPN 归一化）由现有服务完成 |
| ❌ 移除 `matching/Level1~3` + `MatchOrchestrator` | 确定性匹配由现有服务完成 |
| ❌ 移除 `rules/`（CandidateFilter/Ranker/MajorAlternateAssigner） | 筛选/排序/主替料由现有服务完成 |
| ❌ 移除 `etl/` | 不需要物料镜像同步（物料数据在现有服务侧管理） |
| ❌ 移除 `V2__material_mirror_tables.sql` | 不需要物料镜像表 |
| ✅ 新增 `client/` | 现有 BOM 匹配服务 REST API Client，包含请求/响应 DTO |
| ✅ 新增 `enhance/` | Agent 自建的 AI 增强能力（Level 0、Level 4、MPN 增强、交叉校验、风险分级） |
| ✅ 保留 `pipeline/` | 任务编排是 Agent 核心能力 |
| ✅ 保留 `review/` | 审核工作簿是 Agent 新增能力 |
| ✅ 保留 `llm/` | AI 列映射推断、风险说明是 Agent 新增能力 |
| ✅ 保留 `platform/` | 平台集成逻辑不变 |

### 2.6 数据职责划分（V3.2 重写）

> **V3.2 变更**：由于确定性匹配委托给现有 SpringBoot 服务，Agent 不再需要大规模物料镜像。物料主数据的管理和访问在现有服务侧完成。

BOM 转换涉及两类数据。V3.2 之后，它们分别由不同系统管理：

```
┌──────────────────────────────────┐
│ MySQL: customer_bom              │
│ （BOM Agent 自有库）              │
│                                  │
│  ── Agent 自有表 ──               │
│  bom_job           任务编排       │
│  bom_task          任务队列       │
│  bom_file          上传文件元数据  │
│  bom_match_history 历史沉淀(L0)   │
│  bom_column_profile 列映射模板    │
│  bom_review / bom_review_line    │
│  bom_llm_call      LLM 调用记录  │
│  bom_l4_match_profile  L4 策略   │
│  bom_l4_hint / bom_attr_unit_pair│
│  bom_value_alias / bom_mpn_suffix│
│  bom_mfr_alias                   │
│  bom_param_extraction L4 结果    │
│  bom_match_result  Agent增强结果  │
│                                  │
│  ★ 无物料镜像表                   │
└──────────────────────────────────┘

┌──────────────────────────────────┐
│ 现有 SpringBoot BOM 匹配服务     │
│ （自有数据库，MySQL）             │
│                                  │
│  物料主数据 / MPN 索引 / AVL     │
│  客户信息 / 编码映射 / 客户模板   │
│  早期 BOM 表（bm_het_early_bom） │
│  ★ Agent 通过 REST API 访问      │
└──────────────────────────────────┘
```

**设计要点**：

1. **Agent 不直接访问物料数据**——确定性匹配所需的物料主数据、MPN 索引、AVL、客户信息等全部在现有 SpringBoot 服务侧管理。Agent 通过 REST API 获取匹配结果和未匹配行，不需要自己查询物料表；
2. **Agent 自有库只存编排和增强数据**——`customer_bom` 库只包含 Agent 新增能力所需的表（任务编排、审核工作簿、历史沉淀、L4 配置、LLM 记录）。表数量从 V3.0 的 ~26 张减少到 ~16 张；
3. **L4 参数匹配的物料数据访问**——待定方案：(a) 现有服务扩展 API 提供"按分类+参数查询候选物料"的能力（优选），或 (b) Agent 侧少量镜像 `material_param_norm`（L4 参数匹配专用）。最终方案取决于接口契约设计（§2.9）；
4. **业务表仍走租户隔离**——`bom_job`、`bom_match_history` 等带 `tenant_id` 列，`TenantLineInnerInterceptor` 自动过滤；L4 配置表（`bom_l4_match_profile`）全局共享，加入 `TENANT_IGNORED_TABLES`；
5. **与现有服务的数据归属原则**——"`bom` schema 是业务库的同步副本，Agent 只读；业务主数据的写入一律经过 SpringBoot API"（继承自可行性评估 §数据归属原则）。

### 2.7 与 customer_work 现有模块的交互

| 交互方 | 交互方式 | 内容 |
|--------|---------|------|
| **现有 SpringBoot BOM 匹配服务** | **REST API（运行时）** | **★ V3.2 核心交互——确定性处理全流程委托**：文件上传与解析、模板列映射检测、触发确定性匹配（Level 1~3）、获取匹配结果与未匹配行、补充 Agent 增强匹配结果、早期 BOM 回写、编码映射回写。接口契约见 §2.9 |
| `customer-work-starter` | Maven 依赖（编译期） | Sa-Token 自动装配、`TenantLineInnerInterceptor`、`ChatModelFactory`、`AgentCallTimingMiddleware`、`AttachmentFileStorage`（MinIO）、`WindowCounter`（限流）、Store SPI、`RuntimeWorkDir`、**`MaterialClassifier`（L4 参数匹配）** |
| `customer-admin-server` | HTTP API（运行时） | Agent 注册/注销、发布状态查询、配置下发确认（ACK）、评测触发/结果回写、Token 用量上报 |
| `customer-admin-server` | 跨库门面（运行时） | admin 读取 `customer_bom` 库中的任务统计、匹配率分布、成本聚合，用于运维看板。走 `CustomerWorkFacade` 模式（惰性建池/探测/迁移/销毁关池） |
| `customer-admin-web` | Vue Router 子路由 | BOM 管理页面作为 admin 前端的路由模块，共享 Element Plus 组件库、鉴权拦截器、租户切换 |
| Redis | 共用实例 | Sa-Token 会话、`SessionLock`（任务分布式锁）、限流计数、Nacos 缓存 |
| MinIO | 共用实例 | 上传的客户 Excel、审核工作簿、最终输出文件 |
| Nacos（可选） | 配置中心 | Prompt 版本/模型绑定的热更新通道（admin 写 → BOM 读），与 `customer-work-app-server` 同一模式 |
| Prometheus | 指标暴露 | `bom_agent_*` 命名空间的业务指标 + Micrometer 自动指标，复用平台 Grafana 看板与 SLO 告警 |

### 2.8 starter 能力复用清单

以下列出 `customer-work-starter` 中 BOM Agent 实际复用的能力及其使用方式：

| starter 能力 | BOM Agent 使用方式 | 说明 |
|-------------|-------------------|------|
| **`MaterialClassifier`**（V3.1 新增） | 第 4 级匹配调用 `classifyBatch()` 做 L4 分类+参数抽取；裁决调用 `adjudicate()` | **核心变更**：L4 判定不再自建，复用 starter 的物料智能分类 Agent |
| **Jev `SystemOneClient`**（V3.1 经由 MaterialClassifier 间接复用） | L4 分类(Choice) + 非元器件检测(Noul) + 分类置信度(Score) + 候选裁决(Choice) | 替代 4 个 LLM 调用点，延迟从 ~1s 降至 ~100ms，成本降低 ~78% |
| `ChatModelFactory` | `BomModelGateway` 通过工厂构建模型实例（仅列映射与风险说明两个 LLM 节点） | 获得模型路由、备份切换、超时、重试 |
| `AgentCallTimingMiddleware` | 注册为 BOM Agent 的 LLM 调用中间件 | 获得逐调用 Token 计量与成本归集 |
| `TenantLineInnerInterceptor` | 在 `BomDataSourceConfig` 中配置租户忽略表清单 | 获得全自动 SQL 租户改写 |
| `TenantContext` | API 层注入、异步线程/调度任务中 `runWith` 显式传播 | 获得租户上下文管理 |
| `AttachmentFileStorage` | 文件上传/下载调用 MinIO SPI | 不自建文件存储 |
| `WindowCounter` SPI | 任务创建限流（防止单用户短时间大量提交） | 复用分布式限流基础设施 |
| Sa-Token 自动装配 | `@SaCheckPermission` 注解鉴权 | 不自建鉴权 |
| `CrossTenantOperations` | ETL 同步、运维查询 | 有意的跨租户操作走白名单 |
| Store SPI 模式 | 审核记录、匹配历史的持久化走贫血 DO + BaseMapper + Mapper XML | 与 starter 已有 8 次套用的模式一致 |
| `RuntimeWorkDir` | LLM 临时文件、Excel 处理中间文件 | 不落项目目录，统一走 `${java.io.tmpdir}/customer-work/` |

### 2.9 现有 SpringBoot BOM 匹配服务 API 契约（V3.3 修正——对齐已有接口）

> **V3.3 变更**：经代码审查确认（`com.het.modules.oembom`），现有匹配服务**已有可用的 REST API**，不需要新建接口。
> 核心发现：
> 1. `POST /bmcustomerbom/bmCustomerBom/add`（`BmCustomerBomController#add`）**一个接口完成全部确定性处理**：Excel 解析 → 模板列映射 → 合并/拆分 → Level 1~3 匹配 → 筛选 → 主替料排序，异步写入 `bm_het_early_bom`
> 2. 匹配服务**只维护一套固定转换模板**（`transformTemplateId = c1e57ffbffb34af99e22b794e92c5182`），Agent 需在调用前将客户原始 Excel 转换为标准模板格式
> 3. 匹配结果可通过 `GET /bom/bmHetEarlyBom/list` 分页查询，按 `status` 区分已匹配/未匹配行
>
> 因此，V3.2 中设想的"7 个新建 API"（§2.9.2 A~G）**全部不需要**，改为直接调用已有接口。**P-API 并行工作项取消**。

#### 2.9.1 Agent 调用的已有接口

| # | 接口 | 方向 | 用途 | 对应 Controller |
|---|------|------|------|----------------|
| A | `POST /bmcustomerbom/bmCustomerBom/add` | Agent → 现有服务 | 触发 BOM 转换匹配（上传+解析+匹配一步到位） | `BmCustomerBomController#add` |
| B | `GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}` | Agent → 现有服务 | 轮询转换状态 | `BmCustomerBomController#queryById` |
| C | `GET /bom/bmHetEarlyBom/list?custNo={}&importNo={}&pageNo=1&pageSize=1000` | Agent → 现有服务 | 分页查询匹配结果（已匹配+未匹配行） | `BmHetEarlyBomController#queryPageList` |

#### 2.9.2 接口详细说明

**A. 触发 BOM 转换匹配（单接口完成全流程）**

```
POST /bmcustomerbom/bmCustomerBom/add
Content-Type: application/json
Authorization: <Shiro Token>

Request Body (BmCustomerBom JSON):
{
  "custId": "CUST001",              // 客户编码（het_customer_info.customer_code）
  "projectNo": "P2026-118",         // 项目编号
  "custVersionNo": "V1",            // 客户版本号
  "importFilePath": "http://minio:9000/bom/converted/xxx.xlsx",  // ★ 已转换为标准模板格式的 Excel URL
  "transformTemplateId": "c1e57ffbffb34af99e22b794e92c5182",     // ★ 固定模板 ID
  "dept": "1",                       // 部门（"1"=汽车电子→20前缀，其他→10前缀）
  "mergeTags": "1",                  // 合并位号策略（"1"=标准合并，"2"=加物料等级）
  "materialStatus": "CA,AP",         // 物料状态过滤，逗号分隔
  "isCustomerSupply": "1",           // 是否过滤客供料
  "loaIdentification": "1",          // 是否过滤 LOA 专料
  "amlMatchBrand": "0"              // 是否强制匹配 AML 品牌
}

Response: { "success": true, "message": "添加成功！" }
```

**关键行为**：
- `saveAndImport()` 保存 `BmCustomerBom` 记录后，**异步**调用 `toHetEarlyBom()` 完成全部处理
- 文件通过 `importFilePath`（URL）传入，匹配服务从 URL 下载 Excel，**不走 multipart 上传**
- `transformTemplateId` 决定列映射规则（`BmCustomerTemplate` + `BmCustomerTemplateDatafield` 子表）
- 处理流程：getTemplatePair → readExcelFromUrl → buildFromExcelContent → buildHetEarlyBom（合并/拆分）→ matchHetMaterial（Level 1~3 + 筛选）→ processMajorResort → fillHetMaterialName
- 转换状态通过 `transformHrtBom` 字段和 Redis 锁 `bom_transfer_{bomId}` 追踪

**B. 查询转换状态**

```
GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}

Response (JeecgBoot Result<BmCustomerBom>):
{
  "success": true,
  "result": {
    "id": "uuid",
    "custId": "CUST001",
    "importNo": "CUST001_20261130_153000123",   // 自动生成的批次号（查结果时需要）
    "transformHrtBom": 0,                        // ★ 0=完成, 1=转换中, 2=失败
    "transformTemplateId": "c1e57ffb...",
    "importFilePath": "http://...",
    ...
  }
}
```

**Agent 轮询逻辑**：每 2~5 秒查一次 `transformHrtBom`，直到 `0`（成功）或 `2`（失败）。

**C. 查询匹配结果**

```
GET /bom/bmHetEarlyBom/list?custNo={custId}&importNo={importNo}&pageNo=1&pageSize=1000

Response (JeecgBoot Result<IPage<BmHetEarlyBom>>):
{
  "success": true,
  "result": {
    "records": [
      {
        "id": "uuid",
        "generateNum": 1,                       // 导入顺序号
        "custMaterialNo": "ABC-100",             // 客户物料编码
        "custMaterialType": "电容",              // 客户物料名称
        "description": "100nF 50V X7R 0603",    // 规格描述
        "wrapper": "0603",                       // 封装
        "tagNum": "C1,C2,C5",                   // 位号
        "num": 3.0,                              // 数量
        "unit": "pcs",                           // 单位
        "mpnMaterialNoA": "Murata",              // 客供制造商名称
        "mpnA": "GRM188R71H104KA93D",           // 客供 MPN
        "hetMaterialNo": "20001234",             // ★ HET 物料编码（已匹配时有值）
        "materialName": "...",                   // HET 物料名称
        "hetMpn": "...",                         // HET MPN
        "manufacturerName": "...",               // HET 制造商
        "major": "MAIN",                         // 主料/替代料
        "status": 1,                             // ★ 0=未匹配, 1=已匹配
        "remarks": "AML",                        // 匹配来源标识
        ...
      }
    ],
    "total": 500,
    "size": 1000,
    "current": 1
  }
}
```

**筛选参数**：`custNo`（必填）、`importNo`（必填）、`projectNo`（可选）、`major`（MAIN/ALT）、`status`（0/1）。
**排序**：`ORDER BY generate_num ASC, CASE WHEN major = 'MAIN' THEN 0 ELSE 1 END ASC, id ASC`。

#### 2.9.3 Agent 侧新增职责：Excel 格式转换

> **V3.3 核心变更**：由于匹配服务只支持 1 个固定模板，**Agent 需要自建 Excel 格式转换层**——将客户原始 BOM 转换为标准模板格式后再调用匹配服务。这是 Agent 编排器的核心增值点之一。

```
用户上传客户原始 Excel（任意格式）
  → ExcelConvertService.parseHeaders()           // 解析列头
  → ExcelConvertService.inferColumnMapping()     // AI 推断或历史模板匹配
  → 用户确认列映射
  → ExcelConvertService.convert()                // 生成标准模板格式 Excel
  → 上传到 MinIO 获取 URL
  → BomServiceClient.createCustomerBom()         // 调用匹配服务
  → BomServiceClient.getConvertStatus() 轮询     // 等待完成
  → BomServiceClient.getEarlyBomList()           // 拉取结果
```

**格式转换层（`convert/` 包）**：

| 类 | 职责 |
|---|------|
| `ExcelConvertService` | 接口：parseHeaders / inferColumnMapping / convert |
| `ExcelConvertServiceImpl` | 实现：Apache POI 读写 + 列头识别 + AI/历史模板映射 |
| `ExcelParseResult` | DTO：sheet 信息、候选表头行、预览数据 |
| `ColumnMappingResult` | DTO：映射关系、来源（PROFILE/AI/MANUAL）、签名 |

**标准模板目标列**（对齐 `BmHetBomImportDto` 和 `BmCustomerTemplateDatafield`）：
客户物料编码、客户物料名称、描述/规格、封装、位号、数量、单位、制造商名称1~10、制造商物料编码1~10、物料等级、板别、强制匹配AML。

#### 2.9.4 Agent 调用序列图

```
Agent (customer-bom-server)                    匹配服务 (JeecgBoot oembom)
  │                                                │
  │  1. ExcelConvertService.convert()              │
  │     客户 Excel → 标准模板 Excel                 │
  │                                                │
  │  2. 上传标准 Excel 到 MinIO → fileUrl           │
  │                                                │
  │  3. POST /bmcustomerbom/bmCustomerBom/add ────►│
  │     { importFilePath: fileUrl,                 │
  │       transformTemplateId: 固定值, ... }        │
  │                                                │  saveAndImport() → async toHetEarlyBom()
  │  ◄──── { success: true }                       │  → 解析 → 合并/拆分 → 匹配 → 筛选 → 主替料
  │                                                │
  │  4. 轮询 GET /bmcustomerbom/.../queryById ────►│
  │     每 2~5 秒查一次 transformHrtBom            │
  │  ◄──── { transformHrtBom: 0 }（完成）           │
  │                                                │
  │  5. GET /bom/bmHetEarlyBom/list ──────────────►│
  │     { custNo, importNo, pageSize: 1000 }       │
  │  ◄──── { records: [...], total: 500 }          │
  │                                                │
  │  6. Agent 增强（L0 历史 / L4 参数 / 风险分级）   │
  │                                                │
  │  7. 增强结果写回（通过编辑/批量替代料接口）────►│
  │                                                │
```

#### 2.9.5 契约说明

1. **无需新建 API**：现有匹配服务的 `add`、`queryById`、`list` 接口已满足 Agent 核心调用需求，不需要 P-API 并行工作项；
2. **认证**：匹配服务使用 Shiro 鉴权（`@RequiresPermissions`），Agent 需要使用有 `bmcustomerbom:bm_customer_bom:add` 权限的凭证调用；
3. **文件传递**：通过 URL 传递而非 multipart，Agent 先将转换后的 Excel 上传到 MinIO/文件服务器获取 URL，匹配服务从 URL 下载；
4. **异步模式**：`add` 接口同步保存记录、异步执行匹配（`CompletableFuture.runAsync`），Agent 通过 `queryById` 轮询状态直到 `transformHrtBom != 1`；
5. **幂等注意**：匹配服务的 `add` 接口不支持幂等（每次调用创建新记录），Agent 侧需防止重复提交；
6. **Agent 增强写回**：L0/L4 增强后的候选物料可通过 `BmHetEarlyBomController` 的 `add`（单行添加）、`add-replacement-material`（批量替代料）等现有接口写回。

---

## 三、标准数据模型

### 3.1 标准字段

标准字段与现有「OEMBOM导入模版」30 列一一对应，作为列映射的目标：

| 标准字段 | 模版列 | 说明 |
|---------|--------|------|
| `cust_material_no` | 客户物料编码 | |
| `cust_material_name` | 客户物料名称 | |
| `description` | 描述/规格 | 参数匹配的主要输入 |
| `wrapper` | 封装 | |
| `tag_num` | 位号 | |
| `num` | 数量 | |
| `unit` | 单位 | 现有模版必填，Agent 转换中缺失时默认 `PCS` 并记日志 |
| `material_rank` | 物料等级 | A / B / CCRTL 触发关键料厂家一致 |
| `board_type` | 板别 | |
| `match_aml` | 强制匹配AML | "是" → true |
| `mfr_name_1..10` | 制造商名称1~10 | 与 MPN 成对 |
| `mpn_1..10` | 制造商物料编码1~10 | 第 1 组为主料 |

列映射中未对应到标准字段的客户列标记为 `extra`，原样保留在任务中，并在审核工作簿中展示（解决"模版放不下客户其他信息"的问题）。

### 3.2 数据在任务中的形态

```
源文件行（bom_job_source_row）       客户文件中的每一行，原样 JSON
      │ 列映射
      ▼
标准行（bom_job_source_row.std）     按标准字段取值后的行
      │ 合并 → 拆分 → 算用量
      ▼
整理行（bom_job_line）               一行 = 一组位号 × 一组（制造商, MPN）
      │ 按匹配键去重
      ▼
匹配键（bom_match_key）              匹配的执行单位
      │ 第 0~4 级
      ▼
候选（bom_match_candidate）          匹配键级，可多条，带来源与得分
      │ 筛选（行级）→ 闸门 → 排序 → 主替料
      ▼
结果行（bom_match_result）           整理行级，最终输出到 Excel
```

---

## 四、任务状态机

### 4.1 状态

| 状态 | 含义 | 由谁推进 |
|------|------|---------|
| `CREATED` | 已上传文件、已创建任务 | API |
| `PARSING` → `PARSED` | 解析工作簿，识别 sheet 与表头候选 | worker |
| `MAPPING` | 列映射推断中（模板匹配或 LLM 节点） | worker |
| `MAPPING_PENDING` | 等待用户确认列映射 | 用户（页面确认） |
| `NORMALIZING` | 按映射取值、合并、拆分、算用量、生成匹配键 | worker |
| `MATCHING_DET` | 第 0~3 级确定性匹配 | worker |
| `MATCHING_PARAM` | 第 4 级：L4 判定 + 参数抽取（LLM 分批）+ 候选查询 | worker（可并行多批） |
| `ADJUDICATING` | 候选裁决（LLM 分批） | worker |
| `ASSEMBLING` | 筛选、闸门、排序、主替料、交叉校验、风险分级、生成审核工作簿 | worker |
| `REVIEW_READY` | 审核工作簿可下载 | 用户 |
| `REVIEW_PROCESSING` | 回收审核结果、校验、沉淀、生成最终早期 BOM | worker |
| `COMPLETED` | 完成，可下载最终早期 BOM；可再次上传审核结果覆盖 | — |
| `FAILED` | 某步骤重试耗尽 | 用户可点"重试" |
| `CANCELLED` | 用户取消 | — |

```
CREATED → PARSING → PARSED → MAPPING → MAPPING_PENDING ─(用户确认)→ NORMALIZING
  → MATCHING_DET → MATCHING_PARAM → ADJUDICATING → ASSEMBLING → REVIEW_READY
  ─(用户上传审核)→ REVIEW_PROCESSING → COMPLETED ─(再次上传)→ REVIEW_PROCESSING
任一 worker 步骤失败且重试耗尽 → FAILED ─(用户重试)→ 失败的那一步
```

客户已有确认过的列映射模板且表头完全一致时，`MAPPING` 直接沿用模板，仍进入 `MAPPING_PENDING` 由用户一键确认（页面默认勾选"以后同客户自动确认"后可跳过）。

### 4.2 步骤执行约定

- **幂等**：每个步骤开始时先删除本任务在该步骤的产出（按 `job_id` + 步骤），再重新生成；因此重试、续跑安全。
- **事务**：确定性步骤在单个事务内完成；LLM 批次按批提交，单批失败只重试该批。
- **进度**：`bom_job.progress`（JSONB）记录当前步骤、已完成批次/总批次、各级命中数，供页面轮询。
- **重试**：步骤级最多 3 次，指数退避（10s、60s、300s）；LLM 单次调用另有 2 次结构重试（见 6.2）。
- **超时**：确定性步骤 10 分钟；LLM 批次 3 分钟；超时视为失败进入重试。
- **取消**：用户取消后，worker 在每批之间检查 `bom_job.status`，发现 `CANCELLED` 即停止。

### 4.3 任务队列

`bom_agent.bom_task` 一行一个可执行单元（步骤或 LLM 批次）。worker 领取 SQL：

```sql
UPDATE bom_agent.bom_task t
SET status = 'RUNNING', locked_by = :worker_id, locked_at = now(), attempts = attempts + 1
WHERE t.id = (
  SELECT id FROM bom_agent.bom_task
  WHERE status = 'QUEUED' AND run_after <= now()
    AND (task_type <> 'LLM_BATCH' OR job_id NOT IN (
          SELECT job_id FROM bom_agent.bom_task
          WHERE status = 'RUNNING' AND task_type = 'LLM_BATCH'
          GROUP BY job_id HAVING count(*) >= :per_job_llm_limit))
  ORDER BY priority, id
  FOR UPDATE SKIP LOCKED
  LIMIT 1
)
RETURNING t.*;
```

- 单任务 LLM 批次并发上限 `per_job_llm_limit`（默认 3），在领取时控制；
- 全局 LLM 并发由 LLM 网关控制（见 6.1）；
- 僵死回收：`RUNNING` 且 `locked_at` 超过步骤超时 2 倍的 task 由定时器重置为 `QUEUED`。

`MATCHING_PARAM` 步骤先生成全部批次 task（扇出），所有批次完成后由最后完成的批次投递下一步（扇入，用 `SELECT ... FOR UPDATE` 锁 `bom_job` 判断剩余批次数）。

---

## 五、数据库设计（`bom_agent` schema）

### 5.1 表清单

| 表 | 用途 | 量级估算 |
|----|------|---------|
| `bom_file` | 上传文件元数据 | 每任务 1~N |
| `bom_job` | 转换任务 | 每月约 800 |
| `bom_task` | 任务队列 | 短期，定期清理 |
| `bom_job_source_row` | 源文件行与标准行 | 每任务 ≤ 数千 |
| `bom_job_line` | 整理行 | 同上 |
| `bom_match_key` | 匹配键 | 每任务数百 |
| `bom_param_extraction` | L4 判定与参数抽取结果 | 每任务数百 |
| `bom_match_candidate` | 候选 | 每任务数千 |
| `bom_match_result` | 结果行 | 每任务 ≤ 数千 |
| `bom_review` / `bom_review_line` | 审核提交与逐行结论 | |
| `bom_match_history` | 审核确认沉淀，第 0 级使用 | 累积 |
| `bom_column_profile` | 客户列映射模板 | 每客户若干 |
| `bom_llm_call` | LLM 调用记录与计量 | 累积，可按月分区 |
| `bom_l4_match_profile` | 每个 L4 的参数匹配策略 | 835 |
| `bom_l4_hint` | 位号前缀 / 关键词 → L4 候选 | 数百 |
| `bom_attr_unit_pair` | 数值属性与单位属性配对 | 数百 |
| `bom_value_alias` | 属性取值别名 | 数千 |
| `bom_mpn_suffix_rule` | MPN 包装/后缀规则 | 数百 |
| `material_mpn_norm` | 物料 MPN 归一化索引（夜间刷新） | 约 40 万 |
| `material_param_norm` | 物料归一化参数（夜间刷新） | 约 200 万 |

### 5.2 DDL

```sql
CREATE SCHEMA IF NOT EXISTS bom_agent;
CREATE EXTENSION IF NOT EXISTS pg_trgm;   -- 描述关键词参考候选用；如不允许安装则关闭该功能

-- 5.2.1 文件
CREATE TABLE bom_agent.bom_file (
  id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  file_uuid     uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
  purpose       varchar(20) NOT NULL,     -- SOURCE / REVIEW_EXPORT / REVIEW_UPLOAD / FINAL_EXPORT
  original_name varchar(255) NOT NULL,
  storage_path  varchar(500) NOT NULL,
  size_bytes    bigint NOT NULL,
  sha256        char(64) NOT NULL,
  uploaded_by   varchar(64) NOT NULL,
  created_at    timestamptz NOT NULL DEFAULT now()
);

-- 5.2.2 任务
CREATE TABLE bom_agent.bom_job (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_uuid         uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
  tenant_id        varchar(64) NOT NULL,           -- 租户标识，与 admin sys_tenant 一致
  owner_id         varchar(64) NOT NULL,           -- 用户工号
  owner_dept       varchar(64),
  customer_code    varchar(64) NOT NULL,
  project_no       varchar(64),
  bom_type         varchar(8)  NOT NULL DEFAULT 'OEM',   -- OEM / ODM
  source_file_id   bigint NOT NULL REFERENCES bom_agent.bom_file(id),
  sheet_name       varchar(128),
  header_row       int,
  data_start_row   int,
  column_mapping   jsonb,                          -- 确认后的映射，结构见 6.3
  profile_id       bigint,                         -- 采用的列映射模板
  options          jsonb NOT NULL,                 -- 见下方说明
  status           varchar(24) NOT NULL DEFAULT 'CREATED',
  progress         jsonb NOT NULL DEFAULT '{}'::jsonb,
  stats            jsonb NOT NULL DEFAULT '{}'::jsonb,   -- 各级命中、风险分布
  data_version     jsonb,                          -- 任务开始时物料库/业务副本的同步时间
  prompt_versions  jsonb,                          -- 各 LLM 节点使用的 Prompt 版本与模型
  error_message    text,
  review_file_id   bigint REFERENCES bom_agent.bom_file(id),
  final_file_id    bigint REFERENCES bom_agent.bom_file(id),
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON bom_agent.bom_job (tenant_id, owner_id, created_at DESC);
CREATE INDEX ON bom_agent.bom_job (tenant_id, status);
-- options 示例：
-- {"dept":"2","material_status":["AP","CA"],"exclude_customer_supply":true,
--  "exclude_loa":true,"aml_match_brand":false,"merge_tags":1,
--  "enable_param_match":true,"enable_cross_check":true}

-- 5.2.3 任务队列
CREATE TABLE bom_agent.bom_task (
  id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id      bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  task_type   varchar(24) NOT NULL,       -- STEP / LLM_BATCH / NIGHTLY
  step        varchar(24) NOT NULL,       -- 对应状态机步骤
  batch_no    int,
  payload     jsonb NOT NULL DEFAULT '{}'::jsonb,
  status      varchar(12) NOT NULL DEFAULT 'QUEUED',   -- QUEUED / RUNNING / DONE / FAILED
  priority    int NOT NULL DEFAULT 100,
  attempts    int NOT NULL DEFAULT 0,
  run_after   timestamptz NOT NULL DEFAULT now(),
  locked_by   varchar(64),
  locked_at   timestamptz,
  last_error  text,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON bom_agent.bom_task (status, run_after, priority, id);
CREATE INDEX ON bom_agent.bom_task (job_id, task_type, status);

-- 5.2.4 源文件行
CREATE TABLE bom_agent.bom_job_source_row (
  id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id     bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  row_no     int NOT NULL,                -- 源文件中的行号（1 起）
  raw        jsonb NOT NULL,              -- {列字母: 单元格文本}
  std        jsonb,                       -- 标准字段取值
  extra      jsonb,                       -- 未映射到标准字段的列
  skip_reason varchar(64),                -- 空行 / 小计行 / 表尾说明等
  UNIQUE (job_id, row_no)
);

-- 5.2.5 整理行
CREATE TABLE bom_agent.bom_job_line (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id           bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  line_no          int NOT NULL,
  source_row_nos   int[] NOT NULL,        -- 合并来源行
  tag_num          text,
  num              numeric(18,4),
  unit             varchar(16),
  cust_material_no varchar(128),
  cust_material_name varchar(255),
  description      text,
  wrapper          varchar(128),
  material_rank    varchar(16),
  board_type       varchar(64),
  match_aml        boolean NOT NULL DEFAULT false,
  mfr_name         varchar(255),          -- 拆分后的一组
  mpn              varchar(255),
  mfr_group_no     int NOT NULL DEFAULT 1, -- 1 = 拆分时的主料组
  key_id           bigint,                -- → bom_match_key.id
  UNIQUE (job_id, line_no)
);
CREATE INDEX ON bom_agent.bom_job_line (job_id, key_id);

-- 5.2.6 匹配键
CREATE TABLE bom_agent.bom_match_key (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id           bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  key_hash         char(40) NOT NULL,
  cust_material_no varchar(128),
  mpn_raw          varchar(255),
  mpn_upper        varchar(255),
  mpn_norm         varchar(255),
  mfr_name         varchar(255),
  description      text,
  wrapper          varchar(128),
  cust_material_name varchar(255),
  designator_prefix varchar(16),          -- 由位号提取：R / C / L / U ...
  material_rank    varchar(16),
  match_aml        boolean NOT NULL DEFAULT false,
  det_level        varchar(16),           -- 命中的最高确定性级别，未命中为空
  param_status     varchar(24),           -- PENDING / DONE / SKIPPED_NO_PROFILE / SKIPPED_NO_DESC / FAILED
  line_count       int NOT NULL,
  UNIQUE (job_id, key_hash)
);
CREATE INDEX ON bom_agent.bom_match_key (job_id, cust_material_no);
CREATE INDEX ON bom_agent.bom_match_key (job_id, mpn_upper);

-- 5.2.7 L4 判定与参数抽取
CREATE TABLE bom_agent.bom_param_extraction (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id           bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  key_id           bigint NOT NULL REFERENCES bom_agent.bom_match_key(id) ON DELETE CASCADE,
  purpose          varchar(12) NOT NULL DEFAULT 'MATCH',  -- MATCH / CROSS_CHECK
  level4_code      varchar(16),
  l4_confidence    numeric(4,3),
  raw_attrs        jsonb,                 -- LLM 原始输出
  norm_attrs       jsonb,                 -- 归一化后：{attr: {text, number, unit}}
  missing_hard     text[],
  llm_call_id      bigint,
  created_at       timestamptz NOT NULL DEFAULT now(),
  UNIQUE (key_id, purpose)
);

-- 5.2.8 候选（匹配键级）
CREATE TABLE bom_agent.bom_match_candidate (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id           bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  key_id           bigint NOT NULL REFERENCES bom_agent.bom_match_key(id) ON DELETE CASCADE,
  material_code    varchar(32),           -- AVL 型号查不到时为空
  source           varchar(16) NOT NULL,  -- HISTORY / MAPPING / MPN / MPN_EU / MPN_NORM / MPN_PREFIX / AVL / AVL_UNRESOLVED / PARAM / KEYWORD
  source_detail    jsonb,                 -- 命中依据：映射记录、AVL 制造商、参数对照等
  base_score       numeric(5,2) NOT NULL, -- 0~100
  equiv_group      int,                   -- 参数匹配：可比属性完全相同的候选同组
  attr_diff        jsonb,                 -- 参数匹配：逐属性一致/不一致/缺失
  llm_decision     varchar(12),           -- PICK / REJECT / null
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON bom_agent.bom_match_candidate (job_id, key_id);

-- 5.2.9 结果行（整理行级）
CREATE TABLE bom_agent.bom_match_result (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id           bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  line_id          bigint NOT NULL REFERENCES bom_agent.bom_job_line(id) ON DELETE CASCADE,
  seq              int NOT NULL,          -- 同一整理行的第几个结果（多个公司料号时）
  material_code    varchar(32),
  candidate_id     bigint,
  source           varchar(16),
  score            numeric(5,2),
  major            varchar(4) NOT NULL,   -- MAIN / ALT
  match_status     smallint NOT NULL,     -- 0 未匹配 / 1 已匹配
  risk_level       varchar(8) NOT NULL,   -- GREEN / YELLOW / ORANGE / RED / GRAY
  reason_codes     text[] NOT NULL DEFAULT '{}',
  reason_text      text,
  alt_candidates   jsonb,                 -- 前 3 候选摘要（供审核下拉）
  filtered_out     jsonb,                 -- 被筛选排除的候选及规则（供说明）
  review_decision  varchar(16),           -- 审核后回填
  final_material_code varchar(32),
  UNIQUE (line_id, seq)
);
CREATE INDEX ON bom_agent.bom_match_result (job_id, risk_level);

-- 5.2.10 审核
CREATE TABLE bom_agent.bom_review (
  id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id         bigint NOT NULL REFERENCES bom_agent.bom_job(id) ON DELETE CASCADE,
  upload_file_id bigint NOT NULL REFERENCES bom_agent.bom_file(id),
  reviewer_id    varchar(64) NOT NULL,
  status         varchar(12) NOT NULL,     -- PROCESSING / ACCEPTED / PARTIAL / REJECTED
  summary        jsonb,                    -- 确认/改选/指定/驳回/无效 行数
  created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE bom_agent.bom_review_line (
  id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  review_id      bigint NOT NULL REFERENCES bom_agent.bom_review(id) ON DELETE CASCADE,
  result_id      bigint NOT NULL REFERENCES bom_agent.bom_match_result(id) ON DELETE CASCADE,
  decision       varchar(16) NOT NULL,     -- CONFIRM / PICK_2 / PICK_3 / SPECIFY / REJECT / NONE
  specified_code varchar(32),
  comment        text,
  valid          boolean NOT NULL,
  invalid_reason varchar(128)
);

-- 5.2.11 历史沉淀
CREATE TABLE bom_agent.bom_match_history (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id        varchar(64) NOT NULL,           -- 租户标识
  customer_code    varchar(64) NOT NULL,
  rule_type        varchar(16) NOT NULL,    -- default / special，沿用客户规则类型
  group_abbreviation varchar(64),
  cust_material_no varchar(128),
  mpn_norm         varchar(255),
  desc_hash        char(40),               -- 描述+封装归一化后的哈希
  level4_code      varchar(16),
  material_code    varchar(32) NOT NULL,
  decision         varchar(16) NOT NULL,   -- CONFIRM / PICK / SPECIFY
  original_code    varchar(32),            -- 系统原推荐
  original_source  varchar(16),
  job_id           bigint NOT NULL,
  reviewer_id      varchar(64) NOT NULL,
  confirmed_at     timestamptz NOT NULL DEFAULT now(),
  is_valid         boolean NOT NULL DEFAULT true,
  invalid_reason   varchar(64)
);
CREATE INDEX ON bom_agent.bom_match_history (customer_code, cust_material_no) WHERE is_valid;
CREATE INDEX ON bom_agent.bom_match_history (customer_code, mpn_norm) WHERE is_valid;
CREATE INDEX ON bom_agent.bom_match_history (group_abbreviation, cust_material_no) WHERE is_valid;

-- 5.2.12 客户列映射模板
CREATE TABLE bom_agent.bom_column_profile (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id        varchar(64) NOT NULL,           -- 租户标识
  customer_code    varchar(64) NOT NULL,
  profile_name     varchar(128) NOT NULL,
  header_signature char(40) NOT NULL,       -- 归一化表头序列的哈希
  header_row_offset int,                    -- 表头相对首个非空行的位置
  mapping          jsonb NOT NULL,          -- {客户列标题: 标准字段 | "extra" | "ignore"}
  auto_confirm     boolean NOT NULL DEFAULT false,
  source           varchar(16) NOT NULL,    -- AGENT / IMPORTED_FROM_BM（从 bm_customer_template 导入）
  created_by       varchar(64) NOT NULL,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  UNIQUE (customer_code, header_signature)
);

-- 5.2.13 LLM 调用记录
CREATE TABLE bom_agent.bom_llm_call (
  id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_id          bigint,
  owner_id        varchar(64),
  node            varchar(24) NOT NULL,     -- COLUMN_MAPPING / L4_PARAM / ADJUDICATE / EXPLAIN / OFFLINE_BACKFILL
  model           varchar(64) NOT NULL,
  prompt_version  varchar(16) NOT NULL,
  batch_size      int,
  input_tokens    int,
  output_tokens   int,
  latency_ms      int,
  attempt         smallint NOT NULL,
  status          varchar(12) NOT NULL,     -- OK / SCHEMA_ERROR / TIMEOUT / API_ERROR
  request_digest  jsonb,                    -- 输入摘要（不存全文时）
  response_text   text,                     -- 原始输出，保留 90 天
  created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON bom_agent.bom_llm_call (owner_id, created_at);
CREATE INDEX ON bom_agent.bom_llm_call (job_id);
```

### 5.3 匹配配置表

```sql
-- 每个 L4 的参数匹配策略
CREATE TABLE bom_agent.bom_l4_match_profile (
  level4_code    varchar(16) PRIMARY KEY,
  enabled        boolean NOT NULL,
  hard_attrs     text[] NOT NULL DEFAULT '{}',   -- 逻辑属性代码（已与单位合并）
  soft_attrs     text[] NOT NULL DEFAULT '{}',
  soft_weights   jsonb  NOT NULL DEFAULT '{}'::jsonb,
  source         varchar(8) NOT NULL,            -- AUTO / MANUAL
  note           text,
  updated_by     varchar(64),
  updated_at     timestamptz NOT NULL DEFAULT now()
);

-- 位号前缀 / 关键词 → L4 候选
CREATE TABLE bom_agent.bom_l4_hint (
  id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  hint_type      varchar(12) NOT NULL,          -- PREFIX / KEYWORD
  pattern        varchar(128) NOT NULL,         -- 前缀如 'R'；关键词为正则，如 '(?i)\bMLCC\b|陶瓷电容'
  level4_codes   text[] NOT NULL,
  priority       int NOT NULL DEFAULT 100
);

-- 数值属性与单位属性配对
CREATE TABLE bom_agent.bom_attr_unit_pair (
  value_attr     varchar(64) PRIMARY KEY,       -- capacity
  unit_attr      varchar(64),                   -- unitOfCapacity；值内嵌单位时为空
  quantity_kind  varchar(16) NOT NULL,          -- CAPACITANCE / RESISTANCE / VOLTAGE / CURRENT / POWER / INDUCTANCE / FREQUENCY / LENGTH / TEMPERATURE / NONE
  base_unit      varchar(8) NOT NULL            -- F / Ω / V / A / W / H / Hz / mm / ℃
);

-- 取值别名（文本型属性）
CREATE TABLE bom_agent.bom_value_alias (
  id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  attribute_code varchar(64) NOT NULL,           -- '*' 表示通用
  level4_code    varchar(16),                    -- 为空表示所有 L4
  alias          varchar(128) NOT NULL,
  canonical      varchar(128) NOT NULL,
  UNIQUE (attribute_code, level4_code, alias)
);

-- MPN 后缀规则
CREATE TABLE bom_agent.bom_mpn_suffix_rule (
  id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  manufacturer_code varchar(64),                -- 为空表示通用
  suffix_regex      varchar(128) NOT NULL,      -- 如 '(-?TR|/TR|T/R|#PBF|-LF)$'
  note              varchar(255)
);
```

### 5.4 物料侧派生表（夜间任务刷新）

```sql
CREATE TABLE bom_agent.material_mpn_norm (
  material_code     varchar(32) PRIMARY KEY,
  mpn_upper         varchar(255),
  mpn_norm          varchar(255),
  manufacturer_code varchar(64),
  manufacturer_name varchar(255),
  refreshed_at      timestamptz NOT NULL
);
CREATE INDEX ON bom_agent.material_mpn_norm (mpn_upper);
CREATE INDEX ON bom_agent.material_mpn_norm (mpn_norm text_pattern_ops);

CREATE TABLE bom_agent.material_param_norm (
  material_code  varchar(32) NOT NULL,
  level4_code    varchar(16) NOT NULL,
  attribute_code varchar(64) NOT NULL,          -- 逻辑属性（单位属性已并入数值属性）
  norm_text      varchar(255),
  norm_number    numeric(30,12),               -- 换算到基准单位
  source         varchar(12) NOT NULL,          -- ATTR / DESC_PARSE / LLM_BACKFILL
  PRIMARY KEY (material_code, attribute_code)
);
CREATE INDEX ON bom_agent.material_param_norm (level4_code, attribute_code, norm_text);
CREATE INDEX ON bom_agent.material_param_norm (level4_code, attribute_code, norm_number);
```

刷新方式：写入临时表 `material_param_norm_new`，建好索引后在事务内 `ALTER TABLE ... RENAME` 换表，刷新期间不影响在途任务。

### 5.5 配置表初始化

| 表 | 初始化方式 |
|----|-----------|
| `bom_l4_match_profile` | 按 `material_classification_attribute` 自动生成：必填且可比的属性为硬约束，可比非必填为软约束；硬约束 ≥ 2 的 L4 设 `enabled = true`（当前 86 个，覆盖 77,266 个可用电子料）；其余 252 个 L4 设 `enabled = false`。业务可对分立器件等类别人工补充硬约束后启用（`source = MANUAL`） |
| `bom_attr_unit_pair` | 按命名规则自动配对（`xxx` ↔ `xxxUnit`，`capacity` ↔ `unitOfCapacity` 等），人工复核；值内嵌单位的属性（如 `power` 取值 `1/4W`、温度 `155℃`）`unit_attr` 置空 |
| `bom_value_alias` | 从 `material_private_attribute` 的取值分布整理，例如封装 `805 → 0805`、`402 → 0402`、`207 → 0207`；公差 `±1% → F`、`±5% → J`、`±10% → K` |
| `bom_l4_hint` | 初版按位号惯例：R→电阻类、C→电容类、L→电感类、D→二极管、Q→三极管/场效应管、U/IC→集成电路、Y/X→晶振、F/FU→保险丝、J/CN/P→连接器、SW/K→开关、LED→LED；关键词由 `level4_name`、`level4_name_en`、`component_short_name` 生成 |
| `bom_column_profile` | 从 `bom.bm_customer_template` / `bm_customer_template_datafield` 导入现有模版映射（`source = IMPORTED_FROM_BM`） |

---

## 六、LLM 网关与节点

### 6.1 LLM 网关

| 能力 | 设计 |
|------|------|
| 模型配置 | 配置文件按节点指定 `provider`、`model`、`temperature`（默认 0）、`max_output_tokens`、`timeout_s`；支持备用模型（主模型连续失败 N 次后切换） |
| 接口 | OpenAI 兼容 Chat Completions；优先使用 JSON Schema 结构化输出，不支持时用 JSON 模式 + 服务端校验 |
| 并发 | 每个 worker 进程一个 `asyncio.Semaphore`；全局并发 = worker 数 × 单 worker 并发，配置时按服务商限流额度计算 |
| 重试 | HTTP 429/5xx 与超时：指数退避重试 3 次；结构校验失败：把校验错误附在下一轮消息中重试 2 次 |
| 计量 | 每次调用写 `bom_llm_call`；按用户、按任务汇总 Token；可配置用户月度额度，超额时新任务进入排队并提示 |
| Prompt 版本 | Prompt 文件在 `app/llm/prompts/<node>/v<N>.md`，配置指定生效版本；版本号与模型写入 `bom_job.prompt_versions`。**变更发布门禁**（V2.0 新增）：Prompt 或模型变更走 admin 发布管道——评测集回归 → 指标不下降 → maker-checker 双人复核 → 灰度（指定租户先行） → 全量。admin 下发生效版本号，BOM Agent 收到回调后原子替换。回滚 = 把旧内容作为新版本再发一次（与 admin `CustomerWorkConfigPublisher` 语义一致） |
| 数据最小化 | 只发送匹配所需字段（描述、封装、位号前缀、客户料号、MPN、制造商），不发送客户名称、项目号、租户标识 |

### 6.2 节点通用约定

- 输入输出均为 JSON；输出必须通过 Pydantic 模型校验；
- 每个条目带 `key_id`，服务端校验输出的 `key_id` 集合与输入一致，缺失的条目单独重试一次，仍缺失则标记失败；
- 输出中的枚举值（标准字段名、L4 代码、属性代码、候选料号）必须来自输入中提供的选项，越界值视为校验失败；
- 节点失败不阻塞任务：该批条目标记 `FAILED`，结果行进入"未匹配 / 需人工"，原因代码 `R_LLM_FAILED`。

### 6.3 节点一：列映射（COLUMN_MAPPING）

**触发**：没有命中 `bom_column_profile`，或命中模板但表头签名不一致。

**输入**：

```json
{
  "sheets": [{"name": "BOM", "rows": 812}],
  "selected_sheet": "BOM",
  "header_candidates": [3, 4],
  "preview": [["Item","Qty","Reference","Part Number","Description","Footprint","Manufacturer","Mfr P/N", "Mfr2","Mfr P/N2"], ["1","4","R1,R2,R5,R9","C-1001","RES 10K 1% 0603","0603","Yageo","RC0603FR-0710KL","",""]],
  "target_fields": [{"name":"cust_material_no","label":"客户物料编码"}, {"name":"description","label":"描述/规格"}, "..."],
  "reference_profiles": [{"customer_code":"C001","mapping":{"Part Number":"cust_material_no"}}]
}
```

`preview` 为表头候选行起的前 12 行；`reference_profiles` 取同客户或同集团最近 3 个模板。

**输出**：

```json
{
  "header_row": 3,
  "data_start_row": 4,
  "mappings": [
    {"column": "C", "header": "Reference",   "target": "tag_num",          "confidence": 0.98, "reason": "位号格式 R1,R2"},
    {"column": "D", "header": "Part Number", "target": "cust_material_no", "confidence": 0.95, "reason": "客户料号格式"},
    {"column": "A", "header": "Item",        "target": "ignore",           "confidence": 0.9,  "reason": "序号"}
  ],
  "manufacturer_groups": [
    {"group": 1, "mfr_column": "G", "mpn_column": "H"},
    {"group": 2, "mfr_column": "I", "mpn_column": "J"}
  ],
  "warnings": ["未找到单位列，默认 PCS"]
}
```

**服务端校验**：至少映射 `description`、`cust_material_no`、`mpn_1` 之一；位号列抽样检查格式；数量列可解析为数字的比例 ≥ 90%；同一标准字段不得被映射两次（制造商组除外）。

### 6.4 节点二：L4 判定 + 参数抽取（L4_PARAM）——V3.1 改为调用 MaterialClassifier

> **V3.1 变更**：L4 判定不再是 BOM Agent 内部的 LLM 节点，而是调用 `customer-work-starter` 中独立的 **物料智能分类 Agent**（`MaterialClassifier`）。完整设计见 `物料智能分类Agent设计.md`。

**调用方式**：

```java
// BOM Agent 的 Level4ParamMatcher 中
@Autowired
private MaterialClassifier materialClassifier;

// 批量分类 + 参数抽取
List<ClassificationRequest> requests = unmatchedKeys.stream()
    .map(key -> ClassificationRequest.builder()
        .description(key.name() + " " + key.description() + " " + key.wrapper())
        .l4Candidates(key.l4CandidateMap())   // code → name，≤10 个
        .build())
    .toList();

materialClassifier.classifyBatch(requests)   // 内部走 Jev Fan-out + 确定性参数抽取
    .collectList()
    .flatMap(results -> proceedToMatching(results));
```

**内部处理流程**（由 MaterialClassifier 负责，BOM Agent 视为黑盒）：

1. **Jev 快速分类**（~100ms）：一次 System One 调用同时回答三个问题（Speculative Fan-out）：
   - L4 分类（Choice 原语）→ `level4_code` + `classifyConfidence`
   - 非元器件检测（Noul 原语）→ `isComponent` / `notComponentProbability`
   - 分类置信度（Score 原语）→ `confidenceLevel`（0~3 档）
2. **确定性参数抽取**（优先）：Jev 分类成功后，属性 schema 已知，正则解析已知模式（`100nF` → 容量、`50V` → 电压……），覆盖率 ~85%
3. **LLM 参数补全**（仅不完整时）：只对确定性未能解析的参数调用 LLM，不再请求完整分类
4. **Jev 降级**：Jev 不可用/熔断时，整体降级为 LLM 完整分类+抽取（与 V3.0 节点二逻辑兼容）

**输出格式**（与 V3.0 完全兼容，BOM Agent 下游逻辑无需改动）：

```json
{
  "items": [
    {"key_id": 1201, "level4_code": "11060201", "l4_confidence": 0.95,
     "classification_source": "JEV",
     "attributes": {
       "capacity":  {"value": "100", "unit": "nF", "source_text": "100nF", "extraction_method": "REGEX"},
       "voltage":   {"value": "50",  "unit": "V",  "source_text": "50V", "extraction_method": "REGEX"},
       "temperatureCharacteristic": {"value": "X7R", "source_text": "X7R", "extraction_method": "REGEX"},
       "tolerance": {"value": "K",   "source_text": "±10%", "extraction_method": "ALIAS"},
       "encapsulation": {"value": "0603", "source_text": "0603", "extraction_method": "REGEX"}
     },
     "not_a_component": false, "note": ""}
  ]
}
```

新增字段说明：`classification_source` 为 `JEV`（Jev 分类）/ `LLM`（降级）/ `DETERMINISTIC`（标准模板直接命中）；`extraction_method` 为 `REGEX`（确定性正则）/ `ALIAS`（别名表）/ `LLM`（LLM 补全）。

规则不变：只抽取描述中明确出现的信息，不推测；无法判断 L4 时 `level4_code` 为 null；描述明显不是元器件时 `not_a_component = true`。

### 6.5 节点三：候选裁决（ADJUDICATE）——V3.1 改为调用 MaterialClassifier

> **V3.1 变更**：候选裁决同样提取到物料智能分类 Agent 中，使用 **Jev Choice 原语**替代 LLM 调用。

**触发条件**（不变，满足任一）：L4 置信度 < 0.7；客户缺失硬约束属性；前两个等价组的得分差 < 10；第 1~3 级与参数抽取交叉校验冲突。

**调用方式**：

```java
// 构造裁决请求：context = 客户参数描述，candidates = 等价组编码 → 代表物料描述
AdjudicationRequest request = AdjudicationRequest.builder()
    .context(formatCustomerParams(key))               // 客户参数 + 匹配键信息
    .candidates(formatEquivGroups(topGroups))          // ≤5 个等价组，code → 描述
    .build();

materialClassifier.adjudicate(request)                 // 内部走 Jev Choice
    .defaultIfEmpty(AdjudicationDecision.NONE);        // Jev 不可用时不裁决，全部进审核
```

**内部实现**（由 MaterialClassifier 负责）：
- Jev 可用时：使用 Choice 原语，state = 客户参数 + 候选对比文本，criteria = 各等价组编码 + "none"
- Jev 不可用时：降级为 LLM ADJUDICATE 节点（原 V3.0 逻辑）
- **confidence 门槛**：Jev 返回的 `confidence < 0.6` 时视为 `NONE`（不裁决），避免低置信度的强行选择

**输出**（与 V3.0 兼容）：

```json
{"items": [{"key_id": 1201, "decision": "PICK", "equiv_group": 2, "material_code": "10110022064",
            "adjudication_source": "JEV", "confidence": 0.87,
            "reason": "客户要求 X5R 10V，第 2 组完全一致；第 1 组温度特性为 X7R"}]}
```

`decision` 为 `PICK` 或 `NONE`；`material_code` 必须属于输入候选，且之后仍要经过校验闸门。`adjudication_source` 为 `JEV` / `LLM` / `SKIPPED`（未触发裁决）。

> **注**：`reason` 字段在 Jev 路径下为空（Jev 只给判定不给理由），前端展示时用模板根据参数差异自动生成说明文本。需要自然语言理由时仍可开启 LLM EXPLAIN 节点（6.6 节）。

### 6.6 节点四：风险说明（EXPLAIN，默认关闭）

默认用模板把原因代码转成中文说明（见 7.10），不调用 LLM。开启时，仅对橙、红行生成一句话说明，输入为原因代码和关键差异，Token 很少。

---

## 七、处理规则详细设计

### 7.1 文件解析

```python
class Parser(Protocol):
    name: str
    def detect(self, path: Path, mime: str | None) -> bool: ...
    def parse(self, path: Path) -> ParsedWorkbook: ...

@dataclass
class ParsedWorkbook:
    sheets: list[ParsedSheet]       # 每个 sheet 的单元格文本矩阵（已展开合并单元格）

@dataclass
class ParsedSheet:
    name: str
    cells: list[list[str]]          # 行 × 列，统一为字符串，去首尾空白
    header_candidates: list[int]    # 表头候选行号
```

| 项 | 规则 |
|----|------|
| 支持格式（V1） | `.xlsx`（openpyxl，`read_only=True`, `data_only=True`）、`.xls`（xlrd）、`.csv`（自动识别编码 UTF-8/GBK 与分隔符） |
| 预留 | `PdfParser`、`WordParser` 实现同一接口后注册即可，后续环节不变 |
| 限制 | 文件 ≤ 20 MB；单 sheet ≤ 20,000 行、≤ 200 列；超限直接拒绝 |
| 合并单元格 | 纵向合并的值向下填充（常见于"同一料多个位号"的写法），横向合并只保留左上角 |
| 数字格式 | 料号、MPN 列保持文本，避免 `0603` 变成 `603`、长料号变成科学计数法：openpyxl 读取时若单元格为数值且格式为常规，转为不带小数的整数文本 |
| sheet 选择 | 非空行最多且包含表头候选的 sheet 为默认，页面可改 |
| 表头候选 | 前 30 行中：非空单元格 ≥ 3、以文本为主、下一行起出现数字列的行；按命中常见表头词（位号/Reference/Designator/数量/Qty/料号/P/N/描述/Description 等）打分取前 3 |
| 跳过行 | 全空行、合计/小计行、表尾说明行（只有 1 个非空单元格且长度 > 30）记 `skip_reason` |

### 7.2 列映射

列映射分三条路径，按优先级依次尝试：

**路径 A：标准模板确定性识别（无需 LLM）**

现有 OEMBOM 导入模板的 30 列标题（"客户物料编码"、"客户物料名称"、"描述/规格"、"封装"、"位号"、"数量"、"单位"、"物料等级"、"板别"、"强制匹配AML"、"制造商名称1~10"、"制造商物料编码1~10"）是固定的。系统内置一份**标准列标题 → 标准字段**的确定性映射表。若上传文件的表头行与标准模板标题**精确匹配**（忽略大小写和首尾空白），直接走确定性路径，不调用 LLM。这继承了现有规则"标题是系统识别列的依据，请勿改动模板的列标题文字"。

**路径 B：客户模板复用**

1. 计算表头签名：表头行各单元格小写、去空白后用 `|` 连接取 SHA1。
2. 查 `bom_column_profile`：同客户同签名 → 直接采用；同客户签名不同但表头重合率 ≥ 80% → 作为参考传给 LLM；同集团客户的模板作为参考。

**路径 C：LLM 推断**

3. 路径 A/B 均未命中时调用节点一（COLUMN_MAPPING）。
4. 页面展示映射：每列一行，显示样例值、推断的标准字段、置信度、依据；置信度 < 0.8 的标黄。
5. 用户确认后写入 `bom_job.column_mapping`；勾选"保存为客户模板"时写入 `bom_column_profile`（写回 SpringBoot 模板表待可行性评估附录 C 第 9 条确认）。

> 路径 A 和完全命中的路径 B 仍进入 `MAPPING_PENDING` 由用户确认（除非该客户已勾选"以后自动确认"），但页面默认全部预填为"确认"，用户一键通过即可。

### 7.3 行整理（继承现有规则）

处理顺序与现有实现一致：**按映射取标准字段 → 合并位号 → 拆分 → 算用量**。

**合并**（`options.merge_tags`：0 不合并 / 1 合并 / 2 合并但物料等级不同的不合并）：

```
合并分组键：
  有客户物料编码：  (cust_material_no, mpn_1)            # 编码相同且第 1 组 MPN 相同的并为一行
  无客户物料编码：  (description, wrapper, mpn_1)        # 三项都相同才合并
  merge_tags = 2 时分组键追加 material_rank
位号为空的行不参与合并
合并后位号按源文件出现顺序以 "," 拼接
合并后制造商组处理：
  · 第 1 组 MPN/制造商：由分组键保证相同，取任意一行即可
  · 第 2~10 组：取组内各行第 2~10 组的并集（去重，按源文件顺序），
    多行的第 2 组 MPN 不同时依次编为第 2、3、… 组，上限仍为 10 组
  · 若合并后总组数超过 10，截断并在转换日志记录"合并后制造商组超 10 组，已截断"
```

**拆分**：

- 按制造商组拆分：**以 `mpn_i` 是否有值为准**判断该组是否填写——只填了制造商名称没填 MPN 的组视为未填写，不生成拆分行（继承现有规则："以'制造商物料编码N'是否有值来判断该组是否填写"）。`mpn_i` 非空的每一组生成一行，`mfr_group_no = i`，对应的 `mfr_name_i` 一并带入（可为空）；第 1 组为主料组；
- 同一 MPN 单元格内有换行的，按换行再拆，制造商沿用同组；
- 所有组的 `mpn` 都为空时保留一行，`mpn` 为空。

**算用量**：

| merge_tags | 用量 |
|-----------|------|
| 1（合并） | 按合并后位号个数重算；位号按 `,`、`，`、`;`、空格切分；区间写法 `C10-C15` 展开计数为 6（前后缀字母相同、数字递增时才视为区间）；位号为空的保留文件数量 |
| 2（合并但区分等级） | 被合并各行数量之和 |
| 0（不合并） | 文件中的数量 |

位号区间解析：`^([A-Za-z]+)(\d+)\s*[-~]\s*([A-Za-z]*)(\d+)$`，第二段字母为空或与第一段相同、且结束数字 ≥ 起始数字时展开；否则按单个位号计数并在转换日志中记录"位号格式无法识别"。

### 7.4 匹配键

```
mpn_upper = upper(trim(mpn))
mpn_norm  = mpn_upper 去掉空格、'-'、'_'、'.'，再按 bom_mpn_suffix_rule 剥离包装后缀
desc_norm = 描述转半角、合并连续空白、转大写
key_hash  = sha1(cust_material_no | mpn_upper | upper(mfr_name) | desc_norm | upper(wrapper)
                 | material_rank | match_aml)
designator_prefix = 位号首个元素的前导字母（大写，最长 3 位），如 "C10-C15" → "C"
```

`material_rank` 和 `match_aml` 进入键，是因为它们影响该行能用哪些候选。

### 7.5 客户可用范围（规则类型）

```sql
-- :customer_code
WITH me AS (
  SELECT customer_code,
         coalesce(nullif(rule_type, ''), 'default') AS rule_type,
         nullif(group_abbreviation, '') AS grp
  FROM bom.het_customer_info
  WHERE customer_code = :customer_code
),
scope AS (
  SELECT c.customer_code, me.rule_type
  FROM me
  JOIN bom.het_customer_info c
    ON c.customer_code = me.customer_code
    OR (me.rule_type = 'default' AND me.grp IS NOT NULL
        AND nullif(c.group_abbreviation, '') = me.grp)
)
SELECT * FROM scope;
```

映射、AVL、历史的查询都与 `scope` 连接，并要求记录的 `rule_type = scope.rule_type`。客户不在 `het_customer_info` 中时，范围只含自己、规则类型按 `default`，并在任务日志中提示。

### 7.6 第 0~3 级确定性匹配

全部为"一级一条 SQL、整批处理"，结果写入 `bom_match_candidate`。每级只处理尚未被更高级命中的匹配键（`det_level IS NULL`）；强制匹配 AML 的匹配键只执行第 3 级。

**第 0 级 历史确认**：

```sql
INSERT INTO bom_agent.bom_match_candidate (job_id, key_id, material_code, source, source_detail, base_score)
SELECT DISTINCT ON (k.id, h.material_code)
       k.job_id, k.id, h.material_code, 'HISTORY',
       jsonb_build_object('history_id', h.id, 'by', CASE WHEN h.cust_material_no = k.cust_material_no THEN 'CUST_NO' ELSE 'MPN' END,
                          'confirmed_at', h.confirmed_at),
       100
FROM bom_agent.bom_match_key k
JOIN scope s ON true
JOIN bom_agent.bom_match_history h
  ON h.is_valid AND h.customer_code = s.customer_code AND h.rule_type = s.rule_type
 AND ((k.cust_material_no <> '' AND h.cust_material_no = k.cust_material_no)
   OR (k.mpn_norm <> '' AND h.mpn_norm = k.mpn_norm))
WHERE k.job_id = :job_id AND NOT k.match_aml
ORDER BY k.id, h.material_code, h.confirmed_at DESC;
```

**第 1 级 编码映射**：

```sql
INSERT INTO bom_agent.bom_match_candidate (job_id, key_id, material_code, source, source_detail, base_score)
SELECT k.job_id, k.id, mp.het_item_number, 'MAPPING',
       jsonb_build_object('mapping_customer', mp.customer_id), 100
FROM bom_agent.bom_match_key k
JOIN bom.bm_ctoh_item_mapping mp ON mp.customer_item_number = k.cust_material_no
JOIN scope s ON s.customer_code = mp.customer_id AND coalesce(mp.rule_type, 'default') = s.rule_type
WHERE k.job_id = :job_id AND k.cust_material_no <> '' AND NOT k.match_aml
  AND k.det_level IS NULL;
```

**第 2 级 MPN**（三个子级依次执行，前一子级命中的键不再进入后一子级）：

```sql
-- 2a 精确（含欧亚转换：维护了对照的先换成亚洲 MPN，没维护的用原 MPN）
INSERT INTO bom_agent.bom_match_candidate (job_id, key_id, material_code, source, source_detail, base_score)
SELECT k.job_id, k.id, n.material_code,
       CASE WHEN c.mpn_asia IS NULL THEN 'MPN' ELSE 'MPN_EU' END,
       jsonb_build_object('query_mpn', coalesce(upper(c.mpn_asia), k.mpn_upper)),
       CASE WHEN c.mpn_asia IS NULL THEN 95 ELSE 90 END
FROM bom_agent.bom_match_key k
LEFT JOIN bom.bm_mpn_correspond c ON upper(trim(c.mpn_europe)) = k.mpn_upper
JOIN bom_agent.material_mpn_norm n ON n.mpn_upper = coalesce(upper(trim(c.mpn_asia)), k.mpn_upper)
WHERE k.job_id = :job_id AND k.mpn_upper <> '' AND NOT k.match_aml AND k.det_level IS NULL;

-- 2b 归一化相等
... JOIN bom_agent.material_mpn_norm n ON n.mpn_norm = k.mpn_norm ...   -- source = 'MPN_NORM', base_score = 85

-- 2c 前缀包含（长度差 ≤ 3，且 mpn_norm 长度 ≥ 6，避免短型号误配）
... JOIN bom_agent.material_mpn_norm n
      ON n.mpn_norm LIKE k.mpn_norm || '%' AND length(n.mpn_norm) - length(k.mpn_norm) BETWEEN 1 AND 3
      OR k.mpn_norm LIKE n.mpn_norm || '%' AND length(k.mpn_norm) - length(n.mpn_norm) BETWEEN 1 AND 3
   WHERE length(k.mpn_norm) >= 6 ...                                    -- source = 'MPN_PREFIX', base_score = 70
```

**第 3 级 AVL**：

```sql
INSERT INTO bom_agent.bom_match_candidate (job_id, key_id, material_code, source, source_detail, base_score)
SELECT k.job_id, k.id, n.material_code,
       CASE WHEN n.material_code IS NULL THEN 'AVL_UNRESOLVED' ELSE 'AVL' END,
       jsonb_build_object('avl_mpn', a.mpn, 'avl_mfr', a.manufacturer_name, 'avl_customer', a.customer_no),
       CASE WHEN n.material_code IS NULL THEN 0 ELSE 90 END
FROM bom_agent.bom_match_key k
JOIN bom.bm_bom_avl a ON a.part_number = k.cust_material_no
JOIN scope s ON s.customer_code = a.customer_no AND coalesce(a.rule_type, 'default') = s.rule_type
LEFT JOIN bom_agent.material_mpn_norm n ON n.mpn_upper = upper(trim(a.mpn))
WHERE k.job_id = :job_id AND k.cust_material_no <> ''
  AND (k.match_aml OR k.det_level IS NULL);
```

> 现有系统三条途径"一起查"，即同一行可能同时有映射、MPN、AVL 的结果，再由筛选和去重处理。为保持一致，第 1~3 级的"跳过已命中键"开关默认**关闭**（全部执行），只有第 2b、2c 子级和第 4 级在前面已有结果时跳过。可配置项 `det_short_circuit` 用于后续评估是否改为短路。

### 7.7 制造商一致性判定

用于 AVL 品牌一致、强制匹配 AML、关键料厂家一致三条规则：

```
mfr_match(客户或AVL制造商名 x, 物料 m, 客户 c):
  x' = upper(trim(x))
  若 x' 等于 upper(m.manufacturer_name) 或 upper(m.manufacturer_code)      → 一致
  若存在 bm_manufacturer_mapping(customer_no ∈ scope(c), upper(manufacturer_name) = x')
     且其 internal_name 等于 m.manufacturer_code 或 m.manufacturer_name     → 一致
  若 m.manufacturer_name 形如 "BAIHENG(百亨)"，拆出括号内外两部分逐一比较      → 一致
  否则                                                                      → 不一致
```

`internal_name` 与 `material_master` 中 `manufacturer_code` / `manufacturer_name` 的对应关系需在阶段零用数据验证（见第十四章）。

### 7.8 第 4 级参数匹配（V3.1 改为调用 MaterialClassifier）

**进入条件**：匹配键在第 0~3 级无可用候选（经筛选后为空也算），且有描述或名称，且未强制匹配 AML。

**L4 候选生成**（BOM Agent 侧，`Level4ParamMatcher.java`）：

1. 位号前缀命中 `bom_l4_hint(PREFIX)` 得到 L4 集合 A；
2. 描述 + 名称 + 封装命中 `bom_l4_hint(KEYWORD)` 得到集合 B；
3. 候选 = A ∩ B（非空时）否则 A ∪ B，按优先级取前 10；为空时取该位号前缀下物料数最多的 10 个 L4。
4. 候选中 `bom_l4_match_profile.enabled = false` 的 L4 仍会传入 MaterialClassifier 做判定；若最终判定为未启用的 L4，`param_status = SKIPPED_NO_PROFILE`，不做参数查询（原因代码 `R_L4_NO_PARAM`）。

> **V3.1 变更**：L4 候选生成仍在 BOM Agent 中（依赖 BOM 专属表 `bom_l4_hint` / `bom_l4_match_profile`），但候选生成之后的**分类判定**和**参数抽取**委托给 `MaterialClassifier.classifyBatch()`。详见 6.4 节。

**参数归一化**（V3.1 由 MaterialClassifier 确定性参数抽取实现，配置于 starter `parameter-extraction.patterns`）：

| 类型 | 规则 |
|------|------|
| 数值 + 单位 | 解析 `100nF`、`0.1uF`、`4K7`、`4R7`、`1/4W`、`2.2mΩ`、`10KΩ`；SI 前缀 p/n/u/μ/m/k/K/M/G；`R`、`K`、`M` 作小数点的写法（`4K7 = 4.7k`）；换算到 `base_unit`，保留 12 位有效小数 |
| 文本单选 | 转大写、去空白，查 `bom_value_alias` 得到规范值 |
| 封装 | 纯数字且长度 3 位时左补 0（`805 → 0805`），英制/公制对照（`1608 ↔ 0603`）只在 L4 配置允许时启用 |
| 公差 | `±1%` → `F`、`±5%` → `J`、`±10%` → `K`、`±20%` → `M` 等，按 `bom_value_alias` |
| 温度 | `-55℃`、`-55°C`、`-55` 统一为数值 ℃ |

物料侧 `material_param_norm` 使用同一套函数生成，保证两边口径一致。

**候选查询**（BOM Agent 侧，可通过 `MaterialClassifier.match()` 或直接 SQL）：

```sql
-- V3.1 注：查询目标从 PostgreSQL 改为 MySQL 镜像表（见 2.6 节双数据源策略）
-- :l4  :hard  为 [(attr, kind, text, number)] 的数组展开成 VALUES
WITH cond(attribute_code, norm_text, norm_number) AS (VALUES ROW(:a1, :t1, :n1), ROW(:a2, :t2, :n2))
SELECT p.material_code
FROM customer_bom.material_param_norm p
JOIN cond c ON c.attribute_code = p.attribute_code
 AND ( (c.norm_number IS NOT NULL AND p.norm_number BETWEEN c.norm_number * (1 - 1e-6) AND c.norm_number * (1 + 1e-6))
    OR (c.norm_number IS NULL AND p.norm_text = c.norm_text) )
JOIN customer_bom.material_master_mirror m ON m.material_code = p.material_code
WHERE p.level4_code = :l4
  AND m.status IN (:statuses)                         -- 筛选前置到查询中，减少候选量
  AND LEFT(m.material_code, 2) = :dept_prefix
GROUP BY p.material_code
HAVING COUNT(DISTINCT p.attribute_code) = :hard_count
LIMIT 500;
```

客户缺失某个硬约束属性时：**不放宽**为少一个条件的查询直接出结果，而是放宽后查询、把结果全部标为"参数不全"，并进入裁决或直接定为橙色（见 7.10）。

**评分**：

```
base_score = 60（硬约束全一致）
           + 30 × Σ(w_i × match_i) / Σ(w_i)      # 软约束，仅统计客户提供了的软属性；客户未提供任何软属性时此项按 0.5 计
           + 10 × [客户给了制造商 且 mfr_match 一致]
match_i：一致 = 1，物料侧缺失 = 0.5，不一致 = 0
```

**等价组**：可比属性（硬 + 软）取值完全相同的候选归为一个等价组。同一规格往往有多个品牌的物料，它们都正确，组内不视为"难以区分"；组内按 7.9 的排序规则选代表。判定"候选接近"只比较不同等价组的最高分。

### 7.9 筛选、排序、主替料

**筛选**（行级，对候选逐条判定，记录被哪条规则排除）：

| 顺序 | 规则 | 条件 |
|------|------|------|
| F1 | 料号存在 | `material_code` 在 `material_master` 中（`AVL_UNRESOLVED` 跳过本规则） |
| F2 | 物料状态 | `status = ANY(options.material_status)` |
| F3 | 部门料号段 | `left(material_code, 2) = dept_prefix[options.dept]` |
| F4 | 客供料 | `exclude_customer_supply` 时 `left(material_code, 4) NOT IN customer_supply_prefixes` |
| F5 | 客户专料 | `exclude_loa` 时 `coalesce(nullif(loa_identification,''),'否') = '否'` |
| F6 | AVL 品牌一致 | `aml_match_brand` 且来源为 AVL 时，`mfr_match(avl_mfr, m)` |
| F7 | 强制匹配 AML | `match_aml` 时只保留 `AVL` 来源且 `mfr_match(avl_mfr, m)` |
| F8 | 关键料厂家一致 | `material_rank ∈ key_ranks` 时 `mfr_match(行制造商, m)` |
| F9 | AVL 型号查不到 | `AVL_UNRESOLVED` 在 `material_rank ∈ key_ranks` 时剔除 |

**去重**：同一位号 + 同一客户 MPN 下，同一公司料号只保留一条，来源优先级 AVL 高于其他（继承现有规则）。

**候选排序**（同一整理行内）：

1. 来源优先级：`HISTORY` > `MAPPING` > `MPN` > `MPN_EU` > `AVL` > `MPN_NORM` > `PARAM` > `MPN_PREFIX` > `AVL_UNRESOLVED`
2. `base_score` 降序
3. 优选标识：优选A > 优选B > 优选1(汽电) > 品牌优选 > 空
4. AVL 等级：主力 > 合格 > 试用 > 空
5. 物料状态：AP > CA > NA > YF
6. `material_code` 升序（保证稳定）

**结果行生成**（与现有"多个公司料号 → 主料 + 替代料"语义一致）：

- 第 0~3 级来源的候选：通过筛选的**全部**写成结果行（`seq` 依排序），这与现有系统一致；
- 第 4 级来源：只把排名第 1 的候选写成结果行，其余候选放入 `alt_candidates` 供审核改选，不自动成为替代料行（避免同规格多品牌把 BOM 撑大）；
- `AVL_UNRESOLVED`（AVL 型号在物料库中查不到）：仍写入结果行，公司料号为空，制造商和 MPN 取 AVL 表中的值（即 `source_detail` 中的 `avl_mfr` 和 `avl_mpn`）；但 `material_rank ∈ key_ranks`（A/B/CCRTL 关键料）时由筛选 F9 剔除；
- 无候选（含全部被筛选排除）：写一条 `match_status = 0` 的结果行，**直接复制客户提供的物料短描述、制造商和 MPN**（继承现有规则："若无法匹配到 HET 物料，则直接复制客户提供的物料短描述、制造商和 MPN"）。

**主替料**（按位号分组，继承 `processMajorResort`）：

- 同一位号的所有结果行为一组；组内优先选 `mfr_group_no = 1`（拆分时的主料组）中排序第一的已匹配行为 `MAIN`，其余为 `ALT`；
- 主料组无匹配时，取组内排序第一的已匹配行为 `MAIN`；
- 位号为空的结果行全部为 `MAIN`；
- 同一位号下不允许重复公司料号（闸门第 5 条）。

### 7.10 校验闸门与风险分级

**闸门**（`gate.py`，写结果行之前、审核回收时都执行）：

| # | 检查 | 失败处理 |
|---|------|---------|
| G1 | 料号存在于 `material_master` | 拒绝，`R_GATE_NOT_EXIST` |
| G2 | 通过 F2~F8 | 拒绝，`R_GATE_FILTERED:<规则>` |
| G3 | 参数匹配结果的 L4 = 判定 L4 | 拒绝，`R_GATE_L4` |
| G4 | 参数匹配结果的硬约束与客户参数一致（客户缺失的属性除外） | 拒绝，`R_GATE_PARAM` |
| G5 | 同一位号无重复料号 | 去重 |
| G6 | LLM 裁决返回的料号属于该键的候选集合 | 拒绝，`R_GATE_NOT_CANDIDATE` |

**原因代码**：

| 代码 | 含义 | 等级下限 |
|------|------|---------|
| `R_HIST` | 历史确认复用 | 绿 |
| `R_MAP` | 编码映射命中 | 绿 |
| `R_MPN_EXACT` | MPN 精确命中且制造商一致或客户未填制造商 | 绿 |
| `R_MPN_EU` | 欧亚 MPN 转换后命中 | 黄 |
| `R_AVL` | AVL 命中 | 黄 |
| `R_MPN_NORM` | MPN 归一化后命中 | 黄 |
| `R_PARAM_FULL` | 参数匹配：硬约束全一致，客户提供的软约束全一致，且无接近的其他等价组 | 黄 |
| `R_STATUS_DEV` | 推荐料号为 YF/NA 状态 | 黄（封顶） |
| `R_MPN_PREFIX` | MPN 前缀包含命中 | 橙 |
| `R_PARAM_PARTIAL` | 参数匹配：软约束有不一致或物料侧缺失 | 橙 |
| `R_PARAM_MISSING_HARD` | 客户描述缺少硬约束属性 | 橙 |
| `R_PARAM_CLOSE` | 存在得分接近的其他等价组 | 橙 |
| `R_L4_LOWCONF` | L4 判定置信度 < 0.7 | 橙 |
| `R_LLM_ADJ` | 经 LLM 裁决 | 橙 |
| `R_MFR_DIFF` | 客户填了制造商，与推荐料号制造商不一致（非关键料） | 橙 |
| `R_CROSS_CONFLICT` | 交叉校验冲突：第 1~3 级命中，但客户描述参数与物料硬约束属性不符 | 红 |
| `R_SOURCE_CONFLICT` | 不同来源给出的料号属于不同 L4 | 红 |
| `R_AVL_UNRESOLVED` | AVL 型号在物料库中查不到 | 灰 |
| `R_FILTERED_ALL` | 有候选但全部被筛选排除 | 灰 |
| `R_NO_CANDIDATE` | 无候选 | 灰 |
| `R_L4_NO_PARAM` | 该类物料未启用参数匹配（如集成电路），需 MPN 或人工指定 | 灰 |
| `R_NOT_COMPONENT` | 描述不是元器件 | 灰 |
| `R_LLM_FAILED` | LLM 节点失败 | 灰 |

**定级**：取该结果行所有原因代码中最严重的等级；`R_STATUS_DEV` 只封顶不降级（绿 → 黄）。阈值与代码 → 等级的映射放配置，便于阶段二按测试集结果调整（例如绿色行准确率未达 99% 时把 `R_MPN_EXACT` 调为黄）。

**交叉校验**（`options.enable_cross_check`，默认开启）：对第 1~3 级命中且描述非空的匹配键，在参数匹配阶段一并抽取参数（`purpose = CROSS_CHECK`，与 MATCH 共用批次），与命中物料在 `material_param_norm` 中的硬约束属性比对。只比较双方都有值的属性，任一不一致即 `R_CROSS_CONFLICT`。此项会增加 LLM 调用量，按 7.2 节估算约增加 30%~60% 的参数抽取 Token，可按任务关闭。

### 7.11 审核工作簿

**Sheet「BOM 明细」列定义**：

| 区域 | 列 | 说明 |
|------|----|------|
| 系统隐藏 | `_rid` | 结果行 ID |
| 系统隐藏 | `_sig` | `HMAC(job_uuid, _rid, material_code)`，用于回收时校验行未错位 |
| 源信息 | 源文件行号 | 合并行显示 `12,13,14` |
| 源信息 | 客户原始列 | 所有映射为标准字段与 `extra` 的列，取第一个来源行的值；位号、数量显示整理后的值 |
| 结果 | 主/替、风险等级、匹配来源、匹配度 | 风险等级单元格按颜色填充 |
| 结果 | 公司料号、物料名称、物料描述、公司 MPN、制造商、物料状态、优选标识、AVL 等级 | |
| 结果 | 原因说明 | 原因代码转中文 |
| 结果 | 候选 2、候选 3 | 料号 + 简述 |
| 审核 | 审核结论 | 数据验证下拉：确认 / 改选候选2 / 改选候选3 / 指定料号 / 驳回 |
| 审核 | 指定料号 | 审核结论为"指定料号"时必填 |
| 审核 | 审核备注 | |

- 冻结首行与源信息列；开启自动筛选；系统列设置浅灰底色并锁定，审核列不锁定，工作表保护不设密码（仅防误改）；
- 绿色行的"审核结论"预填"确认"，其余为空，用户可按风险等级筛选后批量填充；
- 行顺序按源文件行号，便于和原文件逐行核对。

**其他 Sheet**：汇总（风险分布、来源分布、筛选条件、数据版本、模型与 Prompt 版本）、候选对照（每个非绿行的前 3 候选逐属性对照，不一致的单元格标红）、列映射、转换日志（合并、拆分、跳过行、被筛选排除的候选及规则）。

### 7.12 审核回收与最终输出

1. 读取上传文件的「BOM 明细」，按 `_rid` 定位结果行，校验 `_sig`；签名不符的行视为无效（`invalid_reason = SIG_MISMATCH`），不阻塞其他行。
2. 只读取审核列；对改选与指定的料号执行闸门 G1、G2、G5（不执行 G3、G4，允许人工跨规格选料，但在回执中提示）。
3. 写 `bom_review`、`bom_review_line`，回填 `bom_match_result.review_decision`、`final_material_code`。
4. 未填写审核结论的行：绿色行按"确认"处理，其他行保持原推荐但标记"未审核"。
5. 生成最终早期 BOM Excel（列与 `bm_het_early_bom` 对齐：位号、用量、客户料号、描述、封装、客户制造商、客户 MPN、物料等级、强制 AML、公司料号、物料名称、公司 MPN、制造商、物料状态、主/替、匹配状态、匹配来源、备注），并重新执行主替料计算（人工改选可能改变主料）。
6. 沉淀：确认、改选、指定的行写入 `bom_match_history`；人工指定且有客户料号的行生成"建议新增编码映射"清单（附在最终文件中，并在 P1 回写接口就绪后提交 SpringBoot）。
7. 同一任务可多次上传审核结果，以最后一次为准；历史沉淀按 `(job_id, result_id)` 覆盖。

**历史失效**：夜间任务把 `material_code` 当前状态不在 AP/CA/YF/NA 内的历史记录置为 `is_valid = false`（`invalid_reason = MATERIAL_STATUS`）。

---

## 八、离线任务

| 任务 | 频率 | 内容 | 预估耗时 |
|------|------|------|---------|
| `refresh_mpn_norm` | 每日 02:00，另可手动触发 | 从 `material_master` 重建 `material_mpn_norm` | 1~2 分钟 |
| `refresh_param_norm` | 每日 02:30 | 从 `material_private_attribute` + 属性定义 + 配对/别名规则重建 `material_param_norm`（约 266 万行属性 → 约 200 万行逻辑属性） | 5~15 分钟 |
| `backfill_desc_parse` | 每日，增量 | 对可用状态、L4 已启用参数匹配、但缺少技术属性的物料，按该 L4 `erp_short_desc_flag = 'X'` 的属性及 `short_desc_order` 顺序解析 `material_description`（去掉 `\` 前的制造商简称后按空格切分），逐段按属性类型校验，校验通过写入 `material_param_norm`（`source = DESC_PARSE`） | 1~3 分钟 |
| `backfill_llm` | 手动，一次性 | 描述解析失败的剩余物料，用 L4_PARAM 节点离线补全（`source = LLM_BACKFILL`），抽样人工复核后启用 | 视数量 |
| `invalidate_history` | 每日 | 见 7.12 | 秒级 |
| `cleanup` | 每日 | 删除 30 天前已完成的 `bom_task`；删除 90 天前 `bom_llm_call.response_text`；源文件与中间数据保留期按配置（默认 180 天） | — |
| `sync_check` | 每小时 | 检查 `bom` schema 各表最近同步时间，超过阈值告警 | — |

---

## 九、接口设计

### 9.1 约定

- 前缀 `/api/bom`；请求与响应 JSON，UTF-8；时间 ISO 8601；
- 鉴权：`Authorization: Bearer <sa-token>` 或 `X-Api-Key: <keyId>.<secret>`；Token 来自 admin 登录态（Sa-Token 存 Redis），API Key 来自 admin 签发（见 1.5.2 节）；
- 租户上下文：从 Token 中解析 `tenant_id`，自动注入查询条件；API 不接受客户端传入 `tenant_id`；
- 统一响应：`{"code": 0, "message": "ok", "data": {...}}`；错误时 `code` 非 0；
- 分页：`page`（1 起）、`page_size`（默认 20，最大 100）。

### 9.2 接口清单

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/files` | 上传文件（multipart），返回 `file_uuid` |
| GET | `/files/{file_uuid}` | 下载文件（校验归属） |
| POST | `/jobs` | 创建任务 |
| GET | `/jobs` | 我的任务列表（admin、bom_admin 可查全部） |
| GET | `/jobs/{job_uuid}` | 任务详情与进度 |
| POST | `/jobs/{job_uuid}/cancel` | 取消 |
| POST | `/jobs/{job_uuid}/retry` | 失败后重试 |
| GET | `/jobs/{job_uuid}/sheets` | sheet 列表与表头候选（解析完成后） |
| PUT | `/jobs/{job_uuid}/sheet` | 修改选用的 sheet / 表头行，触发重新映射 |
| GET | `/jobs/{job_uuid}/mapping` | 推断的列映射与样例 |
| PUT | `/jobs/{job_uuid}/mapping` | 确认或修改列映射 |
| GET | `/jobs/{job_uuid}/review-file` | 下载审核工作簿 |
| POST | `/jobs/{job_uuid}/review` | 上传审核后的工作簿（multipart），返回回执 |
| GET | `/jobs/{job_uuid}/final-file` | 下载最终早期 BOM |
| GET | `/customers?keyword=` | 客户检索（读 `bom.het_customer_info`） |
| GET | `/admin/usage` | Token 用量统计（bom_admin） |
| GET/PUT | `/admin/l4-profiles` | L4 参数匹配策略维护（bom_admin） |

### 9.3 关键接口示例

**创建任务**

```http
POST /api/bom/jobs
{
  "file_uuid": "7b0c...",
  "customer_code": "C001",
  "project_no": "P2026-118",
  "bom_type": "OEM",
  "options": {
    "dept": "2",
    "material_status": ["AP", "CA"],
    "exclude_customer_supply": true,
    "exclude_loa": true,
    "aml_match_brand": false,
    "merge_tags": 1,
    "enable_param_match": true,
    "enable_cross_check": true
  }
}
→ 200 {"code":0,"data":{"job_uuid":"a3f1...","status":"CREATED"}}
```

**任务详情**

```json
{
  "job_uuid": "a3f1...", "status": "MATCHING_PARAM",
  "progress": {"step": "MATCHING_PARAM", "batches_done": 4, "batches_total": 9},
  "stats": {"source_rows": 812, "lines": 655, "keys": 371,
            "det_hits": {"HISTORY": 22, "MAPPING": 140, "MPN": 61, "AVL": 18},
            "param_pending": 130},
  "created_at": "2026-11-24T05:10:00Z"
}
```

**确认列映射**

```http
PUT /api/bom/jobs/a3f1.../mapping
{
  "header_row": 3, "data_start_row": 4,
  "mappings": {"C": "tag_num", "D": "cust_material_no", "E": "description", "F": "wrapper", "B": "num", "A": "ignore", "K": "extra"},
  "manufacturer_groups": [{"group": 1, "mfr_column": "G", "mpn_column": "H"}],
  "save_profile": true, "auto_confirm_next_time": false
}
```

**审核回执**

```json
{
  "review_id": 88, "status": "PARTIAL",
  "summary": {"confirm": 512, "pick": 21, "specify": 9, "reject": 4, "unreviewed": 109, "invalid": 3},
  "invalid_lines": [{"source_rows": "233", "reason": "指定料号 10110099999 不存在"},
                    {"source_rows": "301,302", "reason": "指定料号被筛选排除：物料状态 04"}],
  "final_file_uuid": "c9d2..."
}
```

### 9.4 错误码

| code | 含义 |
|------|------|
| 40001 | 参数校验失败 |
| 40002 | 文件格式不支持 / 超出大小或行数限制 |
| 40003 | 列映射不满足最低要求 |
| 40004 | 审核文件不属于该任务或结构不符 |
| 40101 | 未登录或 token 失效 |
| 40301 | 无权访问该任务 |
| 40901 | 任务状态不允许该操作（如未到 REVIEW_READY 就上传审核） |
| 42901 | 超出用户并发任务数或 Token 额度 |
| 50001 | 内部错误 |
| 50301 | LLM 服务不可用（任务会自动重试） |

### 9.5 MCP（可选）

如需接入其他 Agent 平台，在 `bom-agent-api` 上用 FastMCP 暴露任务级工具（`bom_create_job`、`bom_job_status`、`bom_get_review_summary` 等），复用同一套服务函数与鉴权，不新增逻辑。V1 不实现。

---

## 十、测试与评估

| 类型 | 内容 |
|------|------|
| 单元测试 | 合并/拆分/用量（以实现说明 3.3 节示例为基准：R1、R2 合并用量 2；`C10-C15` 计数 6；一行两组制造商拆两行）；规则类型范围（默认有集团、默认无集团、特殊）；参数归一化（`100nF = 0.1uF`、`4K7`、`1/4W`、`805 → 0805`、`±10% → K`）；MPN 归一化与后缀剥离；筛选 F1~F9；主替料；闸门 G1~G6；风险定级 |
| 集成测试 | 用固定的小型物料库快照跑完整状态机，含 LLM 节点的录制回放（固定输入输出），保证可重复 |
| 回归对比 | 同一份标准导入模版分别交给现有 SpringBoot 和本服务（关闭第 0 级、第 4 级、MPN 归一化），比较每个位号的（公司料号集合、主料）是否一致；不一致逐条归因 |
| 测试集评估 | `eval/run.py --set <目录> --model <名称>`：输出可行性评估 8.2 节各项指标，按风险等级拆分准确率，并生成错误样例清单。**评测集管理接入 admin EvalOps**（V2.0）：测试集在 admin 中注册为评测资产，Prompt/模型变更触发自动回归，结果关联发布决策 |
| 压测 | 30 个并发任务（每个 1,000 行，LLM 使用模拟服务按真实延迟返回），观察队列、数据库、耗时 |
| **多租户隔离测试**（V2.0） | 两个租户各创建任务，断言查询结果不串租户、历史沉淀按租户隔离、Token 计量按租户归集 |

---

## 十一、平台集成与运维治理（V2.0 新增）

本章回应平台评估报告中识别的治理风险，确保 BOM Agent 在生产环境中的可靠性。

### 11.1 发布管道

BOM Agent 的 Prompt 版本、模型绑定、核心配置参数的变更，统一走 admin 发布管道：

```
变更提交 → 评测集自动回归 → 指标不下降判定 →
maker-checker 双人复核 → 灰度（指定租户）→ 全量下发 →
BOM Agent 收到回调 → 原子替换生效版本 → 回传 ACK →
admin 确认整批生效 / 超时回滚
```

| 配置项 | 发布粒度 | 灰度方式 |
|--------|---------|---------|
| Prompt 版本（5 个节点各自独立） | 按节点 | 指定租户先用新版本，对照旧版本评测 |
| 模型绑定（主模型 + 备用模型） | 按节点 | 灰度租户走新模型，其余不变 |
| 参数匹配策略（L4 启用/禁用） | 全局 | 新 L4 先在灰度租户启用，评测通过后全量 |
| 筛选/风险分级阈值 | 全局 | 直接发布（确定性规则，评测覆盖即可） |

**发布回滚**：与 admin `CustomerWorkConfigPublisher` 语义一致——回滚 = 把旧内容作为新版本再发一次，历史只增。

### 11.2 评测门禁

Prompt 或模型变更前，必须在评测集上回归通过才允许发布：

| 指标 | 门禁条件 | 说明 |
|------|---------|------|
| 绿色行准确率 | 新版 ≥ 旧版 且 ≥ 99% | 绿色行是用户批量确认的，准确率掉了就是事故 |
| 风险识别召回率 | 新版 ≥ 旧版 且 ≥ 90% | 漏标的高风险行会直接流到下游 |
| 自动匹配率 | 新版 ≥ 旧版 - 2% | 允许小幅波动，但不允许大幅下降 |
| 结构校验通过率 | ≥ 95% | LLM 输出的 JSON 通过 Pydantic 校验的比例 |
| 单次平均 Token | 新版 ≤ 旧版 × 1.3 | 防止 Prompt 膨胀导致成本失控 |

评测集维护：BOM 侧在 `eval/` 目录管理测试集文件，admin 侧注册为评测资产并关联 `agent_code = 'bom_conversion'`。评测执行由 BOM worker 完成（复用同一套匹配引擎），结果上报 admin。

### 11.3 运行时健康检查与装配验证

平台评估指出"最本质的结构性差距是装配正确性没有运行时验证"。BOM Agent 在此方面做专项加固：

**健康检查端点** `GET /health`：

```json
{
  "status": "healthy",
  "checks": {
    "database": {"status": "up", "latency_ms": 3},
    "redis": {"status": "up", "latency_ms": 1},
    "llm_gateway": {"status": "up", "primary_model": "gpt-4o", "backup_model": "glm-4"},
    "material_data": {"status": "up", "mpn_norm_refreshed_at": "2026-11-27T02:15:00Z",
                      "param_norm_refreshed_at": "2026-11-27T02:35:00Z"},
    "platform_registration": {"status": "up", "agent_code": "bom_conversion",
                              "prompt_versions": {"COLUMN_MAPPING": "v3", "L4_PARAM": "v5"}},
    "worker_pool": {"status": "up", "active_workers": 3, "queued_tasks": 12}
  }
}
```

**运行时装配验证**（启动时与每小时定期执行）：

| 检查项 | 验证内容 | 失败处理 |
|--------|---------|---------|
| Prompt 完整性 | 5 个节点当前生效版本的 Prompt 文件存在且非空 | 拒绝启动 / 告警 |
| 模型可达 | 向主模型和备用模型各发一次探测请求 | 探测失败 → 告警，不阻塞（允许网络抖动） |
| 物料数据时效 | `material_mpn_norm` 和 `material_param_norm` 的 `refreshed_at` 在 48 小时内 | 超时 → 告警 + 自动触发刷新 |
| 闸门一致性 | 随机抽样 10 个已完成任务，重放校验闸门，结果一致 | 不一致 → 红色告警，可能是规则变更未同步 |
| 租户隔离 | 创建一个测试租户的 job，断言只能查到自己的数据 | 失败 → 拒绝启动 |
| 配置版本 | admin 下发的生效版本与本地加载的版本一致 | 不一致 → 重新拉取 |

### 11.4 成本归集与预算管控

| 层次 | 机制 | 说明 |
|------|------|------|
| **调用级** | 每次 LLM 调用写 `bom_llm_call`，记录 `input_tokens`、`output_tokens`、`model`、`owner_id`、`job_id` | 排查"为什么推荐了这个料"的完整依据链 |
| **任务级** | `bom_job.stats` 汇总本任务 LLM Token 总量，写入 `bom_job` 完成时 | 页面展示"本次转换消耗" |
| **用户级** | 按 `owner_id` 聚合月度 Token，对接 admin 主体配额（`SubjectQuotaWebFilter` 语义） | 超额时新任务排队并提示，不硬拒 |
| **租户级** | 按 `tenant_id` 聚合，对接 admin 租户配额（`TenantQuotaGuard`） | 自然月对齐，T+1 账单 |
| **平台级** | BOM Agent 的 LLM 调用按 `agent_code = 'bom_conversion'` 标记，接入 admin FinOps 日账单对账 | 与其他 Agent（客服、报价等）的成本分开归集 |

预算超额处理：与平台评估一致——"判定只读、放行后才记账"，被拒的请求不占额度。超额时新任务进入排队并在页面提示"当前额度不足，请联系管理员"，已在途的任务不中断。

### 11.5 审计与合规

| 审计事件 | 记录内容 | 保留期 |
|---------|---------|--------|
| 任务创建 | 操作人、租户、客户、文件 SHA256、转换参数 | 永久 |
| 列映射确认 | 操作人、映射内容、是否保存为模板 | 永久 |
| LLM 调用 | 节点、模型、Prompt 版本、输入摘要、输出、Token、耗时 | 90 天（`response_text` 裁剪后永久保留摘要） |
| 审核提交 | 审核人、逐行决策（确认/改选/指定/驳回）、指定料号 | 永久 |
| 历史沉淀 | 沉淀的映射关系、来源任务、审核人 | 永久 |
| 配置变更 | Prompt/模型/策略变更的发布人、审批人、版本号 | 永久 |

**数据外发审计**：所有发往 LLM 的请求内容记录在 `bom_llm_call.request_digest`（摘要，不含全文），便于回答"哪些数据发出过内网"。客户名称、项目号、租户标识不发送到 LLM（见 6.1 节数据最小化）。

---

