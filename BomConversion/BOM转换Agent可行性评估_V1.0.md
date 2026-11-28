# BOM 转换 Agent 可行性评估

文档编号：HET-BOM-AGENT-20261123-001  
版　　本：V1.0  
编 写 人：AI Agent  
编写日期：2026-11-23  
文档定位：评估基于 Auto-Ontology 构建 BOM 转换 Agent 的技术可行性、架构设计与实施路径

---

## 一、评估背景

### 1.1 现状

BOM 转换系统当前基于 SpringBoot（JeecgBoot）实现，核心流程为：

```
客户 BOM（各种格式）→ 人工整理为标准模板 → 上传 → 合并拆分 → 物料匹配 → 筛选 → 定主替料 → 早期 BOM
```

### 1.2 现有问题

| # | 问题 | 影响 |
|---|------|------|
| 1 | 客户 BOM 格式差异大（xls/word/pdf/txt，单板/套板/多项目） | 无法通用识别，每接入新客户需要适配 |
| 2 | 大客户 BOM 行数多（500~几千行），在线操作体验差 | 翻页、横拖、核对困难 |
| 3 | 国内家电 BOM 缺少 MPN，只有规格描述 | 现有 MPN 匹配途径失效，需人工逐行匹配 |
| 4 | 导入模板格式限制，转换后无法与源文件核对 | 需要导出再两个表格关联检查 |
| 5 | 基础数据维护不及时（AVL/编码映射/制造商映射） | 匹配质量下降 |
| 6 | 物料选型缺乏综合判断（价格/库存/品牌/交期） | 研发需人工跨系统查询 |

### 1.3 目标

借助 Auto-Ontology 项目的语义层能力，构建 BOM 转换 Agent，从三个方向优化：

1. **Agent 驱动格式转换**：自动理解任意格式客户 BOM，消除人工整理环节
2. **Agent 增强物料匹配**：在现有匹配途径基础上增加语义匹配，提升匹配率
3. **历史数据沉淀复用**：用户确认的转换结果自动沉淀为知识库，越用越准

### 1.4 关键约束与前提

| 约束项 | 说明 |
|--------|------|
| 早期 BOM 结果 | 输出为 Excel 文件；如需回写 SpringBoot 业务系统，提供 MCP 或 API 接口 |
| 外部系统集成 | SAP 同步、RabbitMQ 等外部系统交互，通过额外提供的 MCP 或 API 接口完成 |
| Auto-Ontology MCP | 只读，用于语义发现和受控 SQL 执行 |
| 业务数据库 | 物料主数据及匹配基础数据已接入或可接入 Auto-Ontology |

---

## 二、可行性总结

### 2.1 结论

**可行。** Auto-Ontology 的语义层 + MCP 工具链覆盖了 BOM 转换最核心的"物料匹配"环节；
结合回写 MCP/API 接口和外部系统 MCP/API 接口，Agent 可以完成端到端的 BOM 转换流程。

### 2.2 能力覆盖矩阵

| BOM 转换环节 | 承载方 | 能力来源 | 适配度 |
|---|---|---|---|
| **文件解析**（读取 Excel/PDF/TXT） | Agent 本地 | LLM + Python 文件解析库 | ⭐⭐⭐⭐ |
| **① 格式转换**（客户列 → 标准字段） | Agent 本地 | LLM 语义列映射 + 客户 Profile 记忆 | ⭐⭐⭐⭐ |
| **② 合并/拆分/算用量** | Agent 本地 | Python 数据处理逻辑 | ⭐⭐⭐⭐⭐ |
| **③ 物料匹配 — 编码映射** | Auto-Ontology MCP | `search_terms` → `execute_validated_sql` | ⭐⭐⭐⭐⭐ |
| **③ 物料匹配 — MPN 查物料库** | Auto-Ontology MCP | 语义发现 + SQL 生成执行 | ⭐⭐⭐⭐⭐ |
| **③ 物料匹配 — AVL 查询** | Auto-Ontology MCP | 语义发现 + SQL 生成执行 | ⭐⭐⭐⭐⭐ |
| **③ 物料匹配 — 语义匹配**（新增） | Auto-Ontology MCP | 语义层向量检索 + SQL 属性 | ⭐⭐⭐⭐⭐ |
| **④ 物料筛选**（状态/部门/客供/专料） | Auto-Ontology MCP | SQL WHERE 过滤 | ⭐⭐⭐⭐⭐ |
| **⑤ 定主料/替代料** | Agent 本地 | 业务规则逻辑 | ⭐⭐⭐⭐ |
| **结果输出** — Excel | Agent 本地 | Python openpyxl/xlsxwriter | ⭐⭐⭐⭐⭐ |
| **结果回写** — SpringBoot | 业务方 MCP/API | 由业务方提供写入接口 | ⭐⭐⭐⭐⭐ |
| **外部系统** — SAP/RabbitMQ | 业务方 MCP/API | 由业务方提供集成接口 | ⭐⭐⭐⭐⭐ |
| **历史数据沉淀** | Agent 本地 + MCP | 匹配记录写入 + 语义层复用 | ⭐⭐⭐⭐ |

---

## 三、架构设计

### 3.1 整体架构

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                       BOM 转换 Agent（LLM 驱动编排层）                        │
│                                                                             │
│   用户输入：客户 BOM 文件（任意格式）+ 转换参数（客户/部门/筛选条件）            │
│   用户输出：早期 BOM Excel 文件 + 转换报告（映射关系/匹配明细/匹配率）          │
│                                                                             │
├─────────────┬──────────────────────┬────────────────────┬───────────────────┤
│  文件解析模块 │  Auto-Ontology MCP   │  数据处理管道       │  输出/集成模块     │
│             │  （语义查询引擎）      │                    │                   │
│ · Excel 解析 │                      │ · 位号合并/拆分     │ · Excel 生成      │
│ · PDF OCR   │ · search_terms       │ · 用量计算          │ · 回写 MCP/API    │
│ · TXT 解析  │ · get_term           │ · 主料/替代料逻辑   │   (SpringBoot)    │
│ · LLM 列映射│ · get_term_columns   │ · 过滤去重          │ · SAP MCP/API     │
│ · 客户Profile│ · describe_table     │ · 匹配度评分        │ · RabbitMQ        │
│   记忆      │ · get_join_table     │                    │   MCP/API         │
│             │ · execute_validated   │                    │ · 历史记录沉淀     │
│             │   _sql               │                    │                   │
└─────────────┴──────────────────────┴────────────────────┴───────────────────┘
                                     │
                        ┌────────────┴────────────┐
                        │     PostgreSQL 数据库     │
                        │                          │
                        │  bm_plm_item（物料库）     │
                        │  bm_ctoh_item_mapping     │
                        │  bm_mpn_correspond        │
                        │  bm_bom_avl               │
                        │  bm_manufacturer_mapping  │
                        │  het_customer_info        │
                        │  bom_match_history（新增） │
                        └──────────────────────────┘
```

### 3.2 Agent 工作流

```
┌──────────────────────────────────────────────────────────────────────────┐
│                        Agent 端到端工作流                                  │
│                                                                          │
│  ┌─────────┐    ┌──────────┐    ┌──────────┐    ┌──────────┐            │
│  │ Step 1   │    │ Step 2    │    │ Step 3    │    │ Step 4    │            │
│  │ 文件解析  │───→│ 格式转换  │───→│ 数据整理  │───→│ 物料匹配  │            │
│  │          │    │          │    │          │    │          │            │
│  │ 读取文件  │    │ LLM 推断  │    │ 合并位号  │    │ 四级降级  │            │
│  │ 识别结构  │    │ 列映射    │    │ 拆分行   │    │ + 语义匹配│            │
│  │ 提取数据  │    │ 客户Profile│    │ 算用量   │    │          │            │
│  └─────────┘    └──────────┘    └──────────┘    └────┬─────┘            │
│                                                      │                   │
│  ┌─────────┐    ┌──────────┐    ┌──────────┐         │                   │
│  │ Step 7   │    │ Step 6    │    │ Step 5    │         │                   │
│  │ 输出/集成 │←───│ 结果组装  │←───│ 筛选排序  │←────────┘                   │
│  │          │    │          │    │          │                              │
│  │ 生成Excel│    │ 定主替料  │    │ 状态/部门 │                              │
│  │ 回写API  │    │ 补未匹配  │    │ 客供/专料 │                              │
│  │ 沉淀历史 │    │ 匹配度   │    │ 厂家一致  │                              │
│  └─────────┘    └──────────┘    └──────────┘                              │
└──────────────────────────────────────────────────────────────────────────┘
```

### 3.3 物料匹配详细流程（核心环节）

匹配是 BOM 转换的核心，Agent 执行五级降级匹配，前四级通过 Auto-Ontology MCP 执行：

```
┌─────────────────────────────────────────────────────────────────────┐
│                                                                     │
│  第 0 级：历史匹配复用（新增）                                        │
│  └─ 查历史确认记录：同客户 + 同客户料号 / 同 MPN / 相似规格            │
│     命中 → 直接使用，标记"来源：历史确认"                             │
│      ↓ 未命中                                                       │
│                                                                     │
│  第 1 级：编码映射（最精确）                                          │
│  └─ Auto-Ontology MCP 查 bm_ctoh_item_mapping                      │
│     "客户编码 + 客户料号 → 公司料号"                                  │
│      ↓ 未命中                                                       │
│                                                                     │
│  第 2 级：MPN 匹配（行业通用编号）                                    │
│  ├─ Auto-Ontology MCP 查 bm_mpn_correspond（欧洲 → 亚洲 MPN）       │
│  └─ Auto-Ontology MCP 查 bm_plm_item（按 MPN 匹配物料）             │
│      ↓ 未命中                                                       │
│                                                                     │
│  第 3 级：客户认可清单（AVL/AML）                                     │
│  └─ Auto-Ontology MCP 查 bm_bom_avl → 拿到 MPN → 查 bm_plm_item   │
│      ↓ 未命中                                                       │
│                                                                     │
│  第 4 级：Agent 语义匹配（新增，Auto-Ontology 增强）                   │
│  ├─ Agent 从描述/规格/封装提取关键参数（大类/阻值/容值/封装尺寸等）     │
│  ├─ Auto-Ontology MCP 按参数组合查 bm_plm_item                      │
│  ├─ Agent 对候选物料逐项比对，给出匹配度评分                          │
│  └─ 结合物料状态/库存/价格排序，推荐 Top N                            │
│      ↓ 仍未命中                                                     │
│                                                                     │
│  第 5 级：未匹配兜底                                                 │
│  └─ 保留客户原始信息，标记"未匹配"，输出到 Excel 供人工处理            │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

### 3.4 MCP 工具调用示例

以"第 2 级 MPN 匹配"为例，Agent 通过 Auto-Ontology MCP 执行的完整调用链：

```
1. search_terms("MPN")
   → 找到术语 "Manufacturer Part Number"，确认其映射到 bm_plm_item.mpn

2. get_term_columns(term_id)
   → 获取 bm_plm_item 表的 mpn 列信息，以及 table_id

3. get_join_table(table_id)        # 若需跨 bm_mpn_correspond 表
   → 获取 bm_plm_item 与 bm_mpn_correspond 的 JOIN 字段

4. Agent 生成 SQL（遵循 auto-ontology-sql-gen 规则）：
   SELECT p.item_number, p.item_name, p.mpn, p.mfg_name, p.status
   FROM bm_plm_item p
   WHERE p.mpn = '客户填的MPN'
     AND p.status IN ('CA', 'AP')
     AND p.item_number LIKE '10%'
   LIMIT 10

5. execute_validated_sql(sql)
   → 返回匹配到的公司物料列表
```

---

## 四、三大优化方案与 Auto-Ontology 的映射

### 4.1 方案一：Agent 驱动格式转换

| 环节 | 实现方式 | 依赖组件 |
|------|---------|---------|
| 文件读取 | Python openpyxl/pdfplumber/csv | Agent 本地 |
| 表头识别 | LLM 分析文件内容，识别表头行和数据行 | Agent LLM |
| 列映射推断 | LLM 根据列标题和列内容语义推断对应标准字段 | Agent LLM |
| 客户 Profile 记忆 | 首次映射确认后保存，后续同客户复用 | Agent 本地存储 |
| 映射确认 | 输出映射关系供用户审核 | Agent 交互 |
| 转换日志 | 记录每列映射依据、每行处理方式 | Agent 本地 |

**Auto-Ontology 的作用**：此环节 Auto-Ontology 不直接参与，但语义层中的术语定义
（如"客户物料编码"、"制造商物料编码"的业务含义）可辅助 LLM 更准确地推断列映射。

### 4.2 方案二：Agent 增强物料匹配

| 匹配途径 | 实现方式 | 依赖组件 |
|---------|---------|---------|
| 途径 1：编码映射 | MCP 查 bm_ctoh_item_mapping | Auto-Ontology MCP |
| 途径 2：MPN 匹配 | MCP 查 bm_mpn_correspond + bm_plm_item | Auto-Ontology MCP |
| 途径 2 增强：MPN 模糊匹配 | Agent 处理 MPN 前后缀差异后再查 MCP | Agent LLM + Auto-Ontology MCP |
| 途径 3：AVL 匹配 | MCP 查 bm_bom_avl + bm_plm_item | Auto-Ontology MCP |
| **途径 4（新增）：语义匹配** | Agent 提取参数 → MCP 组合条件查询 → Agent 评分排序 | Agent LLM + Auto-Ontology MCP |
| 匹配度可视化 | Agent 对每条结果生成匹配明细 | Agent 本地 |
| 综合选料推荐 | 结合匹配度/状态/库存/价格排序 | Agent LLM + 业务方 MCP/API |

**Auto-Ontology 的核心价值**：

- **语义发现**：Agent 不需要硬编码表结构，通过 `search_terms` → `get_term_columns`
  动态了解"物料编码"、"MPN"、"制造商"等概念在数据库中的物理位置
- **SQL 生成质量**：遵循 `auto-ontology-sql-gen` 规则集，生成的 SQL 经过
  `execute_validated_sql` 白名单校验，安全可控
- **JOIN 路径保障**：`get_join_table` 确保跨表查询（如 MPN 差异表关联物料库）
  使用正确的 JOIN 字段，不会因猜测而出错

### 4.3 方案三：历史数据沉淀与复用

| 沉淀类型 | 数据来源 | 存储方式 | 复用场景 |
|---------|---------|---------|---------|
| 客户列映射记忆 | 方案一用户确认的映射 | Agent 本地 JSON/DB | 同客户后续上传自动复用 |
| 物料匹配记录 | 用户确认的匹配结果 | 写入匹配历史表（通过回写 MCP/API） | 相同料号/MPN/规格优先使用历史结果 |
| 人工补料记录 | 未匹配行用户手动选择 | 通过回写 MCP/API 自动写入映射表 | 自动补充 bm_ctoh_item_mapping |
| 匹配纠正记录 | 用户修改系统推荐结果 | 写入匹配历史表 | 调整匹配策略权重 |

**Auto-Ontology 的作用**：

- 历史匹配记录表（如 `bom_match_history`）接入 Auto-Ontology 后，Agent 可通过
  语义层直接查询"某客户某物料编码历史上匹配过哪些公司料号"
- 写入操作通过业务方提供的回写 MCP/API 完成，Auto-Ontology 语义层自动感知新数据

---

## 五、接口需求清单

### 5.1 Auto-Ontology MCP 工具（已有，只读）

| 工具 | 用于 BOM 转换的场景 |
|------|-------------------|
| `check_readiness` | Agent 启动时检查语义层是否就绪 |
| `search_terms` | 搜索"物料编码"、"MPN"、"制造商"等业务术语 |
| `get_term` | 确认术语含义，获取同义词和关联术语 |
| `get_term_columns` | 获取术语映射的物理列（如"MPN"→ bm_plm_item.mpn） |
| `get_term_sql_attributes` | 获取已审核的 SQL 表达式（如物料状态分类规则） |
| `describe_table` | 查看表的完整结构 |
| `get_join_table` | 获取表间 JOIN 路径（跨表匹配必用） |
| `execute_validated_sql` | 执行匹配查询 SQL |

### 5.2 业务方需新增提供的 MCP/API 接口

| 接口 | 方向 | 用途 | 优先级 |
|------|------|------|--------|
| **早期 BOM 写入** | Agent → SpringBoot | 将转换结果写入 bm_het_early_bom | P0（核心） |
| **匹配历史写入** | Agent → SpringBoot | 保存用户确认的匹配记录，供后续复用 | P1（增值） |
| **编码映射写入** | Agent → SpringBoot | 人工补料后自动补充 bm_ctoh_item_mapping | P1（增值） |
| **客户 BOM 记录写入** | Agent → SpringBoot | 创建 bm_customer_bom 上传记录 | P1（与现有系统对接时） |
| **SAP 物料编码映射同步** | Agent → SAP（经 SpringBoot） | 新增映射同步到 SAP | P2（扩展） |
| **PLM 物料数据查询** | RabbitMQ → Agent（经 SpringBoot） | 物料库数据变更通知 | P2（扩展） |
| **客户/项目信息查询** | Agent → OA（经 SpringBoot） | 获取客户和项目基本信息 | P2（扩展） |

### 5.3 接口协议建议

如果以 MCP 方式提供写入工具，建议遵循以下规范：

```python
# 示例：早期 BOM 写入 MCP 工具定义
ToolSpec(
    name="write_early_bom",
    description="将 BOM 转换结果写入早期 BOM 表。每次调用写入一个上传批次的全部行。",
    parameters={
        "customer_bom_id": "上传记录 ID",
        "items": [
            {
                "tag_num": "位号",
                "num": "用量",
                "cust_material_no": "客户物料编码",
                "het_material_no": "匹配到的公司料号（可为空）",
                "major": "MAIN 或 ALT",
                "status": "0 未匹配 / 1 已匹配",
                "match_source": "匹配来源：mapping/mpn/avl/semantic/history/manual",
                "match_score": "匹配度评分（0~100）"
            }
        ]
    }
)
```

---

## 六、数据基础准备

### 6.1 需接入 Auto-Ontology 的表

以下表需要作为数据源接入 Auto-Ontology，以便语义层编译术语和 SQL 属性：

| 表 | 用途 | 接入优先级 |
|----|------|-----------|
| `bm_plm_item` | 公司物料库，匹配的"标准答案" | P0 |
| `bm_ctoh_item_mapping` | 客户 → 公司物料编码映射 | P0 |
| `bm_mpn_correspond` | 欧洲 MPN ↔ 亚洲 MPN 对照 | P0 |
| `bm_bom_avl` | 客户认可的制造商和 MPN | P0 |
| `bm_manufacturer_mapping` | 制造商名称映射 | P0 |
| `het_customer_info` | 客户信息（所属集团、规则类型） | P1 |
| `bom_match_history`（新建） | 匹配历史记录，供复用 | P1 |

### 6.2 语义层编译期望

接入后 Auto-Ontology 应编译出以下核心术语：

| 期望术语 | 映射到的表和列 | 用途 |
|---------|--------------|------|
| 物料编码 / HET Material Number | bm_plm_item.item_number | 匹配结果 |
| 制造商物料编码 / MPN | bm_plm_item.mpn | MPN 匹配 |
| 制造商名称 | bm_plm_item.mfg_name | 厂家一致性校验 |
| 物料状态 | bm_plm_item.status | 筛选过滤 |
| 物料名称 | bm_plm_item.item_name | 结果展示 |
| LOA 标识 | bm_plm_item.loa_identification | 客户专料过滤 |
| 客户物料编码映射 | bm_ctoh_item_mapping.customer_item_number → het_item_number | 编码映射匹配 |
| MPN 差异 | bm_mpn_correspond.mpn_europe → mpn_asia | 区域 MPN 转换 |
| 客户认可清单 | bm_bom_avl.mpn + manufacturer_name | AVL 匹配 |
| 制造商名称映射 | bm_manufacturer_mapping.manufacturer_name → internal_name | 厂家名称统一 |

---

## 七、实施路径

### 7.1 分阶段计划

```
阶段一（1~2 周）           阶段二（2~3 周）           阶段三（2~3 周）
数据基础 + 语义层           核心匹配 Agent             完整流程 + 历史沉淀
                                                     
┌─────────────────┐    ┌─────────────────┐    ┌─────────────────┐
│ · 表接入 AO       │    │ · 四级匹配逻辑    │    │ · 文件解析模块    │
│ · 语义层编译       │    │ · 匹配度评分      │    │ · LLM 列映射     │
│ · MCP 验证        │    │ · 语义匹配(新增)  │    │ · 客户 Profile   │
│ · 回写 API 对接   │    │ · 筛选逻辑        │    │ · 历史沉淀复用    │
│ · 验证单表匹配     │    │ · 主替料逻辑      │    │ · Excel 输出     │
│                   │    │ · 匹配率对比验证   │    │ · 端到端验证      │
└─────────────────┘    └─────────────────┘    └─────────────────┘
        │                       │                       │
        ▼                       ▼                       ▼
   验收标准：              验收标准：              验收标准：
   MCP 能正确查询          匹配率 ≥ 现有系统       端到端完成转换
   所有基础数据表          语义匹配覆盖无MPN场景    Excel 输出正确
```

### 7.2 阶段一：数据基础与语义层（1~2 周）

| 任务 | 负责方 | 交付物 |
|------|--------|--------|
| 将 6 张匹配基础数据表接入 Auto-Ontology 数据源 | Auto-Ontology 管理员 | 数据源配置 |
| 编译语义层，生成术语和 SQL 属性 | Auto-Ontology（自动） | Terms 目录 |
| 验证 MCP 语义发现：确认术语覆盖度 | Agent 开发者 | 验证报告 |
| 验证 MCP SQL 执行：单表/跨表匹配查询 | Agent 开发者 | 验证报告 |
| 开发并部署早期 BOM 回写 MCP/API | SpringBoot 开发者 | 接口文档 |
| 建立 bom_match_history 表 | DBA | DDL |

### 7.3 阶段二：核心匹配 Agent（2~3 周）

| 任务 | 负责方 | 交付物 |
|------|--------|--------|
| 实现 Agent 匹配编排逻辑（五级降级） | Agent 开发者 | Python Agent 代码 |
| 实现 MPN 模糊匹配增强（前后缀处理） | Agent 开发者 | 匹配规则 |
| 实现语义匹配（规格描述 → 参数提取 → 组合查询） | Agent 开发者 | 语义匹配模块 |
| 实现匹配度评分和排序 | Agent 开发者 | 评分算法 |
| 实现物料筛选逻辑 | Agent 开发者 | 筛选规则 |
| 实现主料/替代料逻辑 | Agent 开发者 | 业务规则 |
| 用历史 BOM 数据对比匹配率 | Agent 开发者 + 业务方 | 匹配率报告 |

### 7.4 阶段三：完整流程与历史沉淀（2~3 周）

| 任务 | 负责方 | 交付物 |
|------|--------|--------|
| 实现文件解析模块（Excel/PDF/TXT） | Agent 开发者 | 解析模块 |
| 实现 LLM 语义列映射 | Agent 开发者 | 列映射模块 |
| 实现客户 Profile 记忆 | Agent 开发者 | Profile 存储 |
| 实现 Excel 输出（早期 BOM 格式） | Agent 开发者 | 输出模块 |
| 实现历史匹配记录沉淀与复用 | Agent 开发者 | 历史复用模块 |
| 实现人工补料自动反哺映射表 | Agent 开发者 + SpringBoot | 反哺逻辑 |
| 端到端集成测试 | 全体 | 测试报告 |

---

## 八、风险与对策

| 风险 | 概率 | 影响 | 对策 |
|------|------|------|------|
| 语义层编译质量不足，术语描述不准确 | 中 | 匹配查询可能用错字段 | 人工审核并编辑关键术语；Auto-Ontology 支持术语编辑 |
| 大批量 BOM（>500 行）逐行调 MCP 效率低 | 高 | 转换耗时长 | 批量化：生成一条聚合 SQL 一次查多行的 MPN；或先写临时表再 JOIN 查询 |
| MPN 模糊匹配引入误匹配 | 中 | 匹配准确率下降 | 模糊匹配结果附带匹配度评分，低于阈值的标记为"待确认"而非"已匹配" |
| 回写 MCP/API 接口开发进度 | 低 | 阶段一被阻塞 | 阶段一先以 Excel 输出为主，回写接口可在阶段二再对接 |
| LLM 列映射推断不准（非标格式） | 中 | 格式转换失败 | 首次映射必须经用户确认；保存 Profile 后续复用 |
| 现有系统与新 Agent 数据一致性 | 中 | 两套系统结果不一致 | 渐进式上线：先 Agent 只做匹配增强，不替代现有流程 |

---

## 九、预期收益

| 收益 | 量化预期 | 对应的现有问题 |
|------|---------|--------------|
| **匹配率提升** | 从当前约 60~70% 提升至 85~90%（增加语义匹配 + 历史复用） | 问题 3（无 MPN 场景） |
| **人工整理时间减少** | 格式转换从 30~60 分钟/次降至 2~5 分钟（LLM 自动映射） | 问题 1（格式差异） |
| **新客户接入速度** | 从"开发预转换策略（1~2 周）"降至"首次确认映射（10 分钟）" | 问题 1（通用性低） |
| **基础数据自动维护** | 人工补料自动反哺映射表，减少维护滞后 | 问题 5（维护不及时） |
| **选料综合判断** | 匹配结果附带匹配度/状态/库存/价格等综合信息 | 问题 6（缺乏综合判断） |
| **转换可追溯** | 每行匹配来源、匹配度、映射依据全记录 | 问题 4（无法核对） |

---

## 十、OEM 与 ODM 路径统一

当前 OEM 和 ODM 两条路径独立实现。在 Agent 架构下可统一为一套流程：

| 差异点 | OEM 路径 | ODM 路径 | Agent 统一处理 |
|--------|---------|---------|---------------|
| 输入格式 | 标准 Excel（30 列） | 原理图 BOM（6 列） | LLM 自动识别格式和列含义 |
| 合并拆分 | 有 | 无 | Agent 根据数据特征决定是否合并拆分 |
| 匹配方式 | 编码映射 → MPN → AVL | 精确编码 → 规格模糊 → AI | 统一五级降级，自动选择适用途径 |
| 筛选维度 | 6 维 | 4 维 | 统一筛选框架，参数化控制 |

统一后的好处：一套 Agent 代码，通过参数（OEM/ODM）切换行为，不再维护两套独立流程。

---

## 附录

### A. 术语对照

| 本文术语 | Auto-Ontology 术语 | 说明 |
|---------|-------------------|------|
| 语义层 | Semantic Layer | Auto-Ontology 编译的术语、SQL 属性、关系的集合 |
| 术语 | Term | 一个业务概念，映射到数据库的物理列 |
| SQL 属性 | SQL Attribute | 经审核的 SQL 表达式（如利润率计算公式） |
| 语义发现 | Semantic Discovery | 通过 MCP 工具了解业务数据模型的过程 |
| 受控执行 | Validated Execution | SQL 经白名单校验后在只读事务中执行 |

### B. 相关文档

| 文档 | 位置 | 内容 |
|------|------|------|
| BOM 转换实现说明 | `agentProjects/BOM转换实现说明.html` | 现有 SpringBoot 实现的完整说明 |
| BOM 转换模型说明 | `agentProjects/BOM转换模型说明文档.md` | 数据模型和业务规则 |
| Auto-Ontology MCP 工作流 | `.cursor/skills/auto-ontology-mcp-workflow/SKILL.md` | MCP 工具使用流程 |
| Auto-Ontology SQL 生成规则 | `.cursor/skills/auto-ontology-sql-gen/SKILL.md` | SQL 生成最佳实践 |
| Auto-Ontology 本地启动 | `LOCAL_STARTUP_HET.md` | 本地环境启动手册 |
