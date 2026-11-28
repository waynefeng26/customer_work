# BOM 转换 Agent 实施规格

日期：2026-11-28
上游设计：`BomConversion/BOM转换Agent详细设计.md` V3.1
范围：后端实施（`customer-bom-server` Maven 模块），不含前端

## 关键实施决策

### 1. 包名与模块

- 模块名：`customer-bom-server`
- Java 包名：`com.richard.fyoung.bom`
- 与 `customer-work-app-server`（`com.richard.fyoung.customerwork`）平级
- 依赖 `customer-work-starter`（Maven 编译期依赖）

### 2. DDL 语法（PostgreSQL → MySQL 8.0）

设计文档中的 DDL 使用 PostgreSQL 语法，实施时全部转换为 MySQL 8.0：

| PostgreSQL | MySQL 8.0 |
|---|---|
| `bigint GENERATED ALWAYS AS IDENTITY` | `BIGINT AUTO_INCREMENT PRIMARY KEY` |
| `timestamptz` | `DATETIME(3)` + 应用层 UTC |
| `int[]` / `text[]` | `JSON`（MyBatis TypeHandler 转换） |
| `uuid DEFAULT gen_random_uuid()` | `VARCHAR(36)` + Java `UUID.randomUUID()` |
| `jsonb` | `JSON` |
| `numeric(x,y)` | `DECIMAL(x,y)` |
| `boolean` | `TINYINT(1)` |
| `CREATE SCHEMA bom_agent` | 独立数据库 `customer_bom`，表不带 schema 前缀 |
| `pg_trgm` 扩展 | 不使用（关闭依赖该功能的描述关键词参考候选） |
| `text_pattern_ops` 索引 | 普通 VARCHAR 索引 |
| `RETURNING t.*` | `SELECT` after `UPDATE`（MySQL 不支持 RETURNING） |
| 部分索引 `WHERE is_valid` | 普通索引（MySQL 不支持部分索引），应用层过滤 |

### 3. 建表规范

遵循 customer_work 项目编码规范：
- 所有表必须显式 `COLLATE utf8mb4_unicode_ci`
- 新增业务表一律带 `tenant_id` 列
- 建表统一 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`
- Flyway 迁移脚本放 `src/main/resources/db/migration/`

### 4. 分阶段实施计划

| 阶段 | 范围 | 依赖 |
|---|---|---|
| P0 骨架 | Maven 模块 + Application + 全部配置 + Flyway 迁移（全部表）+ 空包结构 | 无 |
| P1 文件解析与行整理 | ExcelParser + ColumnMapper(A/B) + 行整理 + 匹配键 | P0 |
| P2 确定性匹配 | Level0~3 + 筛选 + 排序 + 主替料 + 闸门 + 风险分级 | P1 |
| P3 任务编排 | 状态机 + 任务队列 + Worker + REST API | P0（可与 P1/P2 并行） |
| P4 LLM 集成 | Gateway + ColumnMapping LLM + Level4Param + Explain | P2 + P3 |
| P5 审核与输出 | 审核工作簿导出/导入 + 历史沉淀 + 最终 BOM | P4 |
| P6 ETL 与平台集成 | 物料同步 + 夜间刷新 + Admin 注册 + 成本上报 + 指标 | P5 |

### 5. 代码结构

```
customer-bom-server/
├─ pom.xml
├─ src/main/java/com/richard/fyoung/bom/
│  ├─ BomAgentApplication.java
│  ├─ config/
│  │  ├─ BomDataSourceConfig.java
│  │  ├─ BomSecurityConfig.java
│  │  ├─ BomTenantConfig.java
│  │  └─ BomProperties.java
│  ├─ api/
│  │  ├─ FileController.java
│  │  ├─ JobController.java
│  │  ├─ MappingController.java
│  │  ├─ ReviewController.java
│  │  └─ AdminController.java
│  ├─ domain/
│  │  ├─ entity/
│  │  ├─ enums/
│  │  └─ dto/
│  ├─ pipeline/
│  │  ├─ BomJobStateMachine.java
│  │  ├─ BomTaskQueue.java
│  │  └─ BomWorkerScheduler.java
│  ├─ parsing/
│  │  ├─ ExcelParser.java
│  │  └─ ColumnMapper.java
│  ├─ normalize/
│  │  ├─ RowMerger.java
│  │  ├─ RowSplitter.java
│  │  ├─ QuantityCalculator.java
│  │  └─ MpnNormalizer.java
│  ├─ matching/
│  │  ├─ CustomerScope.java
│  │  ├─ Level0HistoryMatcher.java
│  │  ├─ Level1CodeMatcher.java
│  │  ├─ Level2MpnMatcher.java
│  │  ├─ Level3AvlMatcher.java
│  │  ├─ Level4ParamMatcher.java
│  │  └─ MatchOrchestrator.java
│  ├─ rules/
│  │  ├─ CandidateFilter.java
│  │  ├─ CandidateRanker.java
│  │  ├─ MajorAlternateAssigner.java
│  │  ├─ GateValidator.java
│  │  └─ RiskGrader.java
│  ├─ review/
│  │  ├─ ReviewWorkbookExporter.java
│  │  ├─ ReviewWorkbookImporter.java
│  │  └─ ReviewSettler.java
│  ├─ llm/
│  │  ├─ BomModelGateway.java
│  │  ├─ ColumnMappingNode.java
│  │  └─ ExplainNode.java
│  ├─ etl/
│  │  ├─ MaterialSyncJob.java
│  │  └─ DerivedTableRefreshJob.java
│  ├─ mapper/
│  └─ platform/
│     ├─ AgentRegistrar.java
│     ├─ ConfigChangeListener.java
│     └─ CostReporter.java
├─ src/main/resources/
│  ├─ application.yml
│  ├─ application-dev.yml
│  ├─ application-prod.yml
│  ├─ db/migration/
│  │  ├─ V1__init_bom_tables.sql
│  │  ├─ V2__material_mirror_tables.sql
│  │  └─ V3__config_seed_data.sql
│  ├─ mapper/
│  │  ├─ MatchingMapper.xml
│  │  ├─ FilterMapper.xml
│  │  └─ EtlMapper.xml
│  └─ prompts/
│     ├─ column_mapping/v1.md
│     └─ explain/v1.md
├─ src/test/java/
└─ docker/
   └─ docker-compose.dev.yml
```

### 6. 与现有代码的集成点

| 集成点 | 说明 |
|---|---|
| `customer-work-starter` | Maven 依赖：Sa-Token、TenantLineInnerInterceptor、ChatModelFactory、AttachmentFileStorage、WindowCounter |
| Redis | 共用实例：Sa-Token 会话、分布式锁、限流计数 |
| MinIO | 共用实例：文件上传/下载 |
| MySQL `customer_admin` | 通过 HTTP API 交互（Agent 注册、配置下发），不直接访问 |
| MySQL `customer_bom` | BOM Agent 自有库，Flyway 独立管理 |

### 7. 注意事项

- BOM 服务是 Spring MVC（非 WebFlux），因为匹配引擎是 CPU 密集的同步操作
- 物料镜像表不走租户过滤（`TENANT_IGNORED_TABLES`）
- 任务队列使用 MySQL `FOR UPDATE SKIP LOCKED`，不额外引入 MQ
- LLM 调用仅 2 个节点保留（列映射 + 风险说明），L4 分类与裁决由 MaterialClassifier/Jev 承担
- 确定性数值必须由确定性工具产出，LLM 只承担"理解结构"与"抽取参数"的角色
