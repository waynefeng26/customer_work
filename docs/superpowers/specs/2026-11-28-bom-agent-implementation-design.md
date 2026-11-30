# BOM 转换 Agent 实施规格（V3——对齐真实接口）

日期：2026-11-30（V3 修订）
上游设计：`BomConversion/BOM转换Agent详细设计.md` V3.3
范围：后端实施（`customer-bom-server` Maven 模块），不含前端

> **V3 核心修正**：经代码审查确认现有匹配服务的真实 API，`client/` 包 DTO 和方法签名全部对齐，新增 `convert/` 格式转换层。详见各节 V3 标注。

## ⚠️ V2 核心修正：BOM Agent 是编排器，不是匹配引擎

V1 实施规格错误地把 `customer-bom-server` 理解为"完整的匹配引擎"，计划从零构建五级匹配 SQL、筛选、主替料、文件解析、行整理等全部逻辑。

**正确理解**：现有 SpringBoot（JeecgBoot）BOM 匹配服务已经是一个成熟的应用，通过 REST API（也可封装为 MCP）提供完整的确定性处理能力。`customer-bom-server` 的角色是**编排器**——调用现有服务完成确定性匹配，自己只负责 AI 增强层。

## 关键架构决策

### 1. 职责划分

| 现有 SpringBoot BOM 匹配服务（REST API） | BOM Agent（`customer-bom-server`，新增） |
|---|---|
| 文件解析（从 URL 读取 Excel，识别 sheet、表头） | ★ **格式转换**（`convert/` 包）：客户原始 Excel → 标准模板格式（V3 新增） |
| 列映射（基于 `bm_customer_template` 的**固定模板**映射） | AI 列映射推断（非标模板时，LLM 节点） |
| 行整理（合并/拆分/算用量） | 第 0 级 历史确认复用（新增） |
| 第 1 级 编码映射（`bm_ctoh_item_mapping`） | 第 4 级 参数匹配（新增：L4 分类 + 参数抽取） |
| 第 2 级 MPN 匹配（含欧亚 MPN 转换） | MPN 归一化增强（新增） |
| 第 3 级 AVL/AML | 交叉校验（新增） |
| 筛选（状态/事业部/客供/LOA/等级/品牌一致） | 风险分级（新增） |
| 主替料分配（优选标识 + AVL 等级） | 审核工作簿生成/回收（新增） |
| 早期 BOM 写入（`bm_het_early_bom`） | 历史沉淀（新增） |
| — | 任务编排（状态机 + 任务队列） |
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
                                           │ REST API（已有接口，见 §3）
                                           │ 或 MCP 工具封装（可选）
                                           ▼
┌──────────────────────────────────────────────────────────────────────┐
│  customer-bom-server（新增，BOM 转换 Agent 编排器）                   │
│  · 任务状态机 + 任务队列                                              │
│  · ★ 格式转换：客户 Excel → 标准模板格式（convert/ 包）                │
│  · 调用现有服务完成确定性匹配（Level 1~3）                             │
│  · 自建 AI 增强：Level 0 历史 / Level 4 参数 / LLM 列映射             │
│  · 审核工作簿 / 风险分级 / 历史沉淀                                   │
│  · LLM 节点（列映射推断 + 风险说明）                                   │
└──────────────────────────────────────────────────────────────────────┘
```

### 3. 现有服务 API 契约 ★ V3 对齐已有接口

> **V3 变更**：经代码审查确认（`com.het.modules.oembom`），现有匹配服务**已有可用 API**，无需新建。

| # | 接口 | 方向 | 用途 |
|---|------|------|------|
| A | `POST /bmcustomerbom/bmCustomerBom/add` | Agent → 匹配服务 | 单接口触发完整匹配（解析 + 映射 + 合并/拆分 + L1~3 + 筛选 + 主替料），入参为 JSON（`BmCustomerBom`），文件通过 `importFilePath` URL 传入 |
| B | `GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}` | Agent → 匹配服务 | 轮询状态（`transformHrtBom`：0=完成, 1=转换中, 2=失败），获取 `importNo` |
| C | `GET /bom/bmHetEarlyBom/list?custNo={}&importNo={}` | Agent → 匹配服务 | 分页查询匹配结果，`status` 筛选：0=未匹配, 1=已匹配 |

**关键约束**：
- 匹配服务**只维护 1 个固定转换模板**（`transformTemplateId = c1e57ffbffb34af99e22b794e92c5182`）
- Agent 必须**先将客户 Excel 转换为标准模板格式**再调用 `add` 接口（格式转换在 `convert/` 包实现）
- 文件通过 URL 传递（非 multipart），Agent 上传标准 Excel 到 MinIO 获取 URL
- `add` 接口同步保存、异步匹配（`CompletableFuture.runAsync`），需轮询状态

**Agent 侧 BomServiceClient 方法签名（P0 骨架已对齐）**：
- `createCustomerBom(CreateBomRequest)` → 对应 A
- `getConvertStatus(String bomId)` → 对应 B
- `getEarlyBomList(EarlyBomQuery)` → 对应 C
- `supplementResult(...)` / `writeEarlyBom(...)` / `writeMapping(...)` → P3/P6 阶段实现

> **P-API 并行工作项取消**：现有接口已满足核心需求，不需要新建 API。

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
| **P0 骨架** | Maven 模块 + 配置 + Agent 自有表 Flyway + 空包结构 + 现有服务 API Client 骨架 + **格式转换层接口** | 无 |
| ~~**P-API**~~ | ~~设计并实现现有服务 API 契约~~ ★ **V3 取消：现有接口已可用** | — |
| **P1 编排 MVP** | 任务状态机 + **格式转换实现** + 调用现有服务完成确定性匹配 + 返回结果 | P0 |
| **P2 AI 列映射** | LLM 列映射推断（非标模板）+ 客户模板存储 | P1 |
| **P3 Level 0 历史** | 历史沉淀表 + 匹配前查历史 + 审核后写入历史 | P1 |
| **P4 Level 4 参数** | L4 分类 + 参数抽取 + 候选查询 + MaterialClassifier | P1 |
| **P5 增强层** | 交叉校验 + MPN 归一化 + 风险分级 | P3 + P4 |
| **P6 审核与输出** | 审核工作簿导出/导入 + 最终 BOM + 回写 | P5 |

### 8. 修订后的代码结构 ★ V3 更新

```
customer-bom-server/
├─ pom.xml
├─ src/main/java/com/richard/fyoung/bom/
│  ├─ BomAgentApplication.java
│  ├─ config/                           # 配置
│  │  ├─ BomProperties.java             # + transformTemplateId 固定模板配置
│  │  ├─ BomSecurityConfig.java
│  │  ├─ BomMybatisPlusConfig.java
│  │  └─ BomServiceClientConfig.java    # RestTemplate Bean
│  ├─ api/                              # Agent 对外 REST API
│  │  ├─ JobController.java
│  │  ├─ MappingController.java
│  │  ├─ ReviewController.java
│  │  └─ AdminController.java
│  ├─ client/                           # ★ 现有 BOM 匹配服务 API Client（V3 对齐真实接口）
│  │  ├─ BomServiceClient.java          # createCustomerBom / getConvertStatus / getEarlyBomList
│  │  ├─ dto/                           # 对齐真实接口的 DTO
│  │  │  ├─ CreateBomRequest.java       # POST /bmcustomerbom/bmCustomerBom/add 入参
│  │  │  ├─ BomStatusResponse.java      # queryById 返回（transformHrtBom 状态）
│  │  │  ├─ EarlyBomQuery.java          # /bom/bmHetEarlyBom/list 查询参数
│  │  │  ├─ EarlyBomPageResponse.java   # 匹配结果分页（嵌套 EarlyBomRow）
│  │  │  └─ SupplementRequest.java      # Agent 补充结果
│  │  └─ BomServiceMcpWrapper.java      # 可选：MCP 工具封装
│  ├─ convert/                          # ★ 格式转换层（V3 新增，Agent 核心增值）
│  │  ├─ ExcelConvertService.java       # 接口：parseHeaders / inferColumnMapping / convert
│  │  ├─ ExcelParseResult.java          # DTO：sheet 信息、候选表头
│  │  ├─ ColumnMappingResult.java       # DTO：映射关系、来源（PROFILE/AI/MANUAL）
│  │  └─ impl/
│  │     └─ ExcelConvertServiceImpl.java # POI 实现 + AI 推断
│  ├─ domain/                           # Agent 领域模型
│  │  ├─ entity/
│  │  ├─ enums/
│  │  └─ dto/
│  ├─ pipeline/                         # 任务编排
│  │  ├─ BomJobStateMachine.java
│  │  ├─ BomTaskQueue.java
│  │  └─ BomWorkerScheduler.java
│  ├─ enhance/                          # ★ AI 增强层（Agent 新增能力）
│  │  ├─ Level0HistoryMatcher.java
│  │  ├─ Level4ParamMatcher.java
│  │  ├─ MpnNormEnhancer.java
│  │  ├─ CrossValidator.java
│  │  └─ RiskGrader.java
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
│  ├─ application.yml                   # + transform-template-id 配置
│  ├─ db/migration/
│  │  └─ V1__init_agent_tables.sql
│  └─ prompts/
│     ├─ column_mapping/v1.md
│     └─ explain/v1.md
└─ docker/
   └─ docker-compose.dev.yml
```

V2→V3 关键变化：
- ✅ **新增 `convert/`**（格式转换层：因匹配服务只支持 1 个固定模板，Agent 需将客户 Excel 转为标准格式）
- ✅ **`client/dto/` 全量替换**（删除 6 个假设性 DTO，新建 4 个对齐真实接口的 DTO）
- ✅ `BomServiceClient` 方法签名对齐（`createCustomerBom` / `getConvertStatus` / `getEarlyBomList`）
- ✅ `BomProperties` 新增 `transformTemplateId` 配置（固定模板 ID）

### 9. 注意事项

- ~~现有匹配服务 API 契约是前置依赖~~ ★ **V3 更新：现有接口已可用，无前置依赖**
- BOM Agent 对现有服务只做**调用**，不直接访问其数据库
- 确定性数值必须由确定性工具产出（现有服务 or Agent 自建的确定性规则），LLM 只承担"理解结构"与"抽取参数"的角色
- **格式转换是 Agent 核心增值点**：匹配服务只支持固定模板，Agent 通过 `ExcelConvertService` 将任意客户 Excel 转换为标准格式
- Level 4 参数匹配的物料数据访问方式待确认：Agent 侧镜像 vs 现有服务扩展 API
- P0 骨架代码已对齐真实接口并通过编译验证（68 源文件全部编译通过）
