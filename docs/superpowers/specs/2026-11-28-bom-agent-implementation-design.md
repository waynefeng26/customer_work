# BOM 转换 Agent 实施规格（V2——架构修正）

日期：2026-11-28（V2 修订）
上游设计：`BomConversion/BOM转换Agent详细设计.md` V3.1
范围：后端实施（`customer-bom-server` Maven 模块），不含前端

## ⚠️ V2 核心修正：BOM Agent 是编排器，不是匹配引擎

V1 实施规格错误地把 `customer-bom-server` 理解为"完整的匹配引擎"，计划从零构建五级匹配 SQL、筛选、主替料、文件解析、行整理等全部逻辑。

**正确理解**：现有 SpringBoot（JeecgBoot）BOM 匹配服务已经是一个成熟的应用，通过 REST API（也可封装为 MCP）提供完整的确定性处理能力。`customer-bom-server` 的角色是**编排器**——调用现有服务完成确定性匹配，自己只负责 AI 增强层。

## 关键架构决策

### 1. 职责划分

| 现有 SpringBoot BOM 匹配服务（REST API） | BOM Agent（`customer-bom-server`，新增） |
|---|---|
| 文件解析（读取 Excel，识别 sheet、表头） | AI 列映射推断（非标模板时，LLM 节点） |
| 列映射（基于 `bm_customer_template` 的模板映射） | 第 0 级 历史确认复用（新增） |
| 行整理（合并/拆分/算用量） | 第 4 级 参数匹配（新增：L4 分类 + 参数抽取） |
| 第 1 级 编码映射（`bm_ctoh_item_mapping`） | MPN 归一化增强（新增） |
| 第 2 级 MPN 匹配（含欧亚 MPN 转换） | 交叉校验（新增） |
| 第 3 级 AVL/AML | 风险分级（新增） |
| 筛选（状态/事业部/客供/LOA/等级/品牌一致） | 审核工作簿生成/回收（新增） |
| 主替料分配（优选标识 + AVL 等级） | 历史沉淀（新增） |
| 早期 BOM 写入（`bm_het_early_bom`） | 任务编排（状态机 + 任务队列） |
| — | LLM 网关（列映射 + 风险说明） |

### 2. 交互模式

```
                          ┌──────────────────────────────────────────┐
                          │  现有 SpringBoot BOM 匹配服务            │
                          │  （JeecgBoot，已有，REST API）            │
                          │  · 文件解析 + 模板列映射                  │
                          │  · 合并/拆分/算用量                       │
                          │  · 第 1~3 级确定性匹配                    │
                          │  · 筛选 + 主替料                         │
                          │  · 早期 BOM 写入                         │
                          └────────────────┬─────────────────────────┘
                                           │ REST API（待设计）
                                           │ 或 MCP 工具封装
                                           ▼
┌──────────────────────────────────────────────────────────────────────┐
│  customer-bom-server（新增，BOM 转换 Agent 编排器）                   │
│  · 任务状态机 + 任务队列                                              │
│  · 调用现有服务完成确定性匹配（Level 1~3）                             │
│  · 自建 AI 增强：Level 0 历史 / Level 4 参数 / LLM 列映射             │
│  · 审核工作簿 / 风险分级 / 历史沉淀                                   │
│  · LLM 节点（列映射推断 + 风险说明）                                   │
└──────────────────────────────────────────────────────────────────────┘
```

### 3. 现有服务 API 契约（待设计，尚未封装）

现有 SpringBoot BOM 匹配服务的 API 需要先设计接口契约再实现。初步需要的接口：

| API | 方向 | 用途 |
|-----|------|------|
| `POST /bom/convert/upload` | Agent → 现有服务 | 上传 Excel，返回 fileId + sheet 列表 + 表头候选 + 预览行 |
| `POST /bom/convert/detect-template` | Agent → 现有服务 | 检测匹配的客户转换模板，返回映射结果 |
| `POST /bom/convert/execute` | Agent → 现有服务 | 触发完整的确定性匹配流程（整理→1~3级→筛选→主替料），返回 jobId |
| `GET /bom/convert/{jobId}/status` | Agent → 现有服务 | 查询匹配任务状态与进度 |
| `GET /bom/convert/{jobId}/result` | Agent → 现有服务 | 获取匹配结果（已匹配行、未匹配行、各级统计） |
| `GET /bom/convert/{jobId}/unmatched` | Agent → 现有服务 | 获取未匹配行（供 Agent 做 Level 4 参数匹配） |
| `POST /bom/convert/{jobId}/supplement` | Agent → 现有服务 | Agent 补充匹配结果（Level 0 历史 / Level 4 参数匹配的结果），触发筛选+主替料 |
| `POST /bom/early-bom/write` | Agent → 现有服务 | 回写最终确认的早期 BOM |
| `POST /bom/mapping/write` | Agent → 现有服务 | 人工指定后补充编码映射 |
| `GET /bom/customer/{code}/templates` | Agent → 现有服务 | 获取客户的转换模板列表 |

> **注意**：这些 API 是**待设计、待实现**的。现有服务目前是面向前端页面的 CRUD 接口，需要为 Agent 调用场景封装新的批量处理接口。这是一项独立的工作，不在 `customer-bom-server` 的实施范围内，但是 Agent 能力的前置依赖。

### 4. 包名与模块

- 模块名：`customer-bom-server`
- Java 包名：`com.richard.fyoung.bom`
- 与 `customer-work-app-server`（`com.richard.fyoung.customerwork`）平级
- 依赖 `customer-work-starter`（Maven 编译期依赖）

### 5. DDL 语法（PostgreSQL → MySQL 8.0）

设计文档中的 DDL 使用 PostgreSQL 语法，实施时转换为 MySQL 8.0（映射规则不变）。

### 6. Agent 自有表（`customer_bom` 库）

由于确定性匹配委托给现有服务，Agent 自有库只包含 **Agent 新增能力** 所需的表：

| 保留 | 表名 | 用途 |
|------|------|------|
| ✅ | `bom_job` | Agent 任务编排 |
| ✅ | `bom_task` | 任务队列 |
| ✅ | `bom_file` | 上传文件元数据（Agent 侧管理） |
| ✅ | `bom_match_history` | 第 0 级历史沉淀（新增能力） |
| ✅ | `bom_column_profile` | AI 列映射的模板存储（新增能力） |
| ✅ | `bom_llm_call` | LLM 调用记录 |
| ✅ | `bom_review` / `bom_review_line` | 审核工作簿流程（新增能力） |
| ✅ | `bom_l4_match_profile` | L4 参数匹配策略（新增能力） |
| ✅ | `bom_l4_hint` | L4 候选提示（新增能力） |
| ✅ | `bom_attr_unit_pair` | 数值属性配对（新增能力） |
| ✅ | `bom_value_alias` | 属性取值别名（新增能力） |
| ✅ | `bom_mpn_suffix_rule` | MPN 归一化后缀规则（新增能力） |
| ✅ | `bom_mfr_alias` | 制造商名称别名（新增能力） |
| ✅ | `bom_param_extraction` | L4 判定与参数抽取结果 |
| 🟡评估 | `bom_match_key` | Level 4 参数匹配可能需要自己的匹配键记录 |
| 🟡评估 | `bom_match_candidate` | Level 0/4 候选存储 |
| 🟡评估 | `bom_match_result` | Agent 增强后的综合结果（与现有服务结果合并） |
| ❌ 移除 | `bom_material_master` | 确定性匹配在现有服务侧，不需要物料镜像 |
| ❌ 移除 | `bom_material_avl` | 同上 |
| ❌ 移除 | `bom_customer_info` | 同上 |
| ❌ 移除 | `bom_mpn_index` | 同上 |
| ❌ 移除 | `bom_job_source_row` | 文件解析在现有服务侧 |
| ❌ 移除 | `bom_job_line` | 合并/拆分在现有服务侧 |
| 🟡评估 | `material_mpn_norm` | MPN 归一化增强可能需要 |
| 🟡评估 | `material_param_norm` | Level 4 参数查询可能需要（取决于现有服务是否扩展 L4 能力） |

> **标注 🟡 的表**：取决于 Level 4 参数匹配的具体实现方式——是在 Agent 侧做查询（需要 `material_param_norm` 等），还是在现有服务侧扩展 API（Agent 只提交参数、现有服务执行查询）。

### 7. 修订后的分阶段实施计划

| 阶段 | 范围 | 依赖 |
|---|---|---|
| **P0 骨架** | Maven 模块 + 配置 + Agent 自有表 Flyway + 空包结构 + 现有服务 API Client 骨架 | 无 |
| **P-API** | **设计并实现**现有 SpringBoot 服务的 API 契约 | 与 P0 并行，业务方参与 |
| **P1 编排 MVP** | 任务状态机 + 调用现有服务完成确定性匹配 + 返回结果 | P0 + P-API |
| **P2 AI 列映射** | LLM 列映射推断（非标模板）+ 客户模板存储 | P1 |
| **P3 Level 0 历史** | 历史沉淀表 + 匹配前查历史 + 审核后写入历史 | P1 |
| **P4 Level 4 参数** | L4 分类 + 参数抽取 + 候选查询 + MaterialClassifier | P1 |
| **P5 增强层** | 交叉校验 + MPN 归一化 + 风险分级 | P3 + P4 |
| **P6 审核与输出** | 审核工作簿导出/导入 + 最终 BOM + 回写 | P5 |

### 8. 修订后的代码结构

```
customer-bom-server/
├─ pom.xml
├─ src/main/java/com/richard/fyoung/bom/
│  ├─ BomAgentApplication.java
│  ├─ config/                           # 配置
│  │  ├─ BomProperties.java
│  │  ├─ BomSecurityConfig.java
│  │  ├─ BomMybatisPlusConfig.java
│  │  └─ BomServiceClientConfig.java    # 现有服务 HTTP Client 配置
│  ├─ api/                              # Agent 对外 REST API
│  │  ├─ JobController.java
│  │  ├─ MappingController.java
│  │  ├─ ReviewController.java
│  │  └─ AdminController.java
│  ├─ client/                           # ★ 现有 BOM 匹配服务 API Client
│  │  ├─ BomServiceClient.java          # REST 调用封装
│  │  ├─ dto/                           # 现有服务请求/响应 DTO
│  │  │  ├─ ConvertRequest.java
│  │  │  ├─ ConvertResult.java
│  │  │  ├─ UnmatchedRow.java
│  │  │  └─ SupplementRequest.java
│  │  └─ BomServiceMcpWrapper.java      # 可选：MCP 工具封装
│  ├─ domain/                           # Agent 领域模型
│  │  ├─ entity/
│  │  ├─ enums/
│  │  └─ dto/
│  ├─ pipeline/                         # 任务编排
│  │  ├─ BomJobStateMachine.java
│  │  ├─ BomTaskQueue.java
│  │  └─ BomWorkerScheduler.java
│  ├─ enhance/                          # ★ AI 增强层（Agent 新增能力）
│  │  ├─ Level0HistoryMatcher.java      # 第 0 级：历史确认复用
│  │  ├─ Level4ParamMatcher.java        # 第 4 级：参数匹配
│  │  ├─ MpnNormEnhancer.java           # MPN 归一化增强
│  │  ├─ CrossValidator.java            # 交叉校验
│  │  └─ RiskGrader.java                # 风险分级
│  ├─ review/                           # 审核工作簿
│  │  ├─ ReviewWorkbookExporter.java
│  │  ├─ ReviewWorkbookImporter.java
│  │  └─ ReviewSettler.java
│  ├─ llm/                              # LLM 节点
│  │  ├─ BomModelGateway.java
│  │  ├─ ColumnMappingNode.java
│  │  └─ ExplainNode.java
│  ├─ mapper/
│  └─ platform/
│     ├─ AgentRegistrar.java
│     └─ CostReporter.java
├─ src/main/resources/
│  ├─ application.yml
│  ├─ db/migration/
│  │  └─ V1__init_agent_tables.sql      # 只有 Agent 自有表
│  └─ prompts/
│     ├─ column_mapping/v1.md
│     └─ explain/v1.md
└─ docker/
   └─ docker-compose.dev.yml
```

关键变化：
- ❌ 移除 `parsing/`（文件解析由现有服务完成）
- ❌ 移除 `normalize/`（行整理由现有服务完成）
- ❌ 移除 `matching/Level1~3`（确定性匹配由现有服务完成）
- ❌ 移除 `rules/`（筛选/排序/主替料由现有服务完成）
- ❌ 移除 `etl/`（不需要物料镜像同步）
- ✅ 新增 `client/`（现有 BOM 匹配服务 API Client）
- ✅ 新增 `enhance/`（Agent 新增的 AI 增强能力）
- ✅ 保留 `pipeline/`（任务编排是 Agent 自有）
- ✅ 保留 `review/`（审核工作簿是 Agent 新增）
- ✅ 保留 `llm/`（LLM 节点是 Agent 新增）
- ✅ Flyway 只管 Agent 自有表（1 个迁移脚本，非 2+12 个表）

### 9. 注意事项

- 现有 SpringBoot BOM 匹配服务的 API 契约是**前置依赖**，需要先设计接口再实现
- BOM Agent 对现有服务只做**调用**，不直接访问其数据库
- 确定性数值必须由确定性工具产出（现有服务 or Agent 自建的确定性规则），LLM 只承担"理解结构"与"抽取参数"的角色
- Level 4 参数匹配的物料数据访问方式待确认：Agent 侧镜像 vs 现有服务扩展 API
- P0 计划和 P1 计划需要基于此修正后重新生成
