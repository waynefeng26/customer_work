# P4 Level 4 参数匹配 — 实施计划

- **日期**：2026-12-01
- **前置**：P1 编排 MVP（✅）、P2 AI 列映射（✅）、P3 Level 0 历史（✅）
- **设计来源**：`BomConversion/BOM转换Agent详细设计.md` V3.2 §7.8 + `物料智能分类Agent设计.md` V1.0
- **状态**：📝 计划

---

## 一、背景与目标

### 1.1 什么是 Level 4 参数匹配

在 BOM 匹配流程中，现有匹配服务执行第 1~3 级确定性匹配（编码映射/MPN/AVL）。
对于 L1~3 均未命中的 GRAY 行，Level 0 历史复用（P3）可以覆盖曾经确认过的物料，
但**全新物料**仍然需要更智能的匹配方式。

**Level 4 参数匹配**是 Agent 自建的 AI 增强层：
1. **L4 分类**：判断物料属于哪个四级分类（如"贴片陶瓷电容 11060201"）
2. **参数抽取**：从客户描述中提取结构化参数（如 `100nF / 50V / X7R / 0603`）
3. **候选查询**：按 L4 + 硬约束参数在物料参数库中查询匹配的公司物料
4. **评分排序**：硬约束+软约束+制造商综合打分，等价组分组

### 1.2 核心流程

```
  GRAY 行（L1~3 + L0 均未命中）
     │
     ▼
  ┌──────────────────┐
  │ L4 候选生成       │  位号前缀 + 关键词 → bom_l4_hint → ≤10 个 L4 候选
  └────────┬─────────┘
           │
  ┌────────▼─────────┐
  │ L4 分类判定       │  LLM 从候选中选一（P4 LLM；后续 P5+ 可升级为 Jev）
  │ + 非元器件检测    │  → level4_code + confidence + isComponent
  └────────┬─────────┘
           │
  ┌────────▼─────────┐
  │ 参数抽取          │  确定性正则（优先） + LLM 补全（兜底）
  │ (ParameterExtractor) │  → norm_attrs: {capacity: {value:100, unit:"nF"}, ...}
  └────────┬─────────┘
           │
  ┌────────▼──────────┐
  │ 候选查询 + 评分    │  SQL: material_param_norm WHERE 硬约束全匹配
  │ (ParamCandidateQuery │  → 评分: 60(硬) + 30(软) + 10(制造商)
  │  + ParamScorer)      │  → 等价组分组
  └────────┬──────────┘
           │
  ┌────────▼──────────┐
  │ 写入候选 + 结果    │  bom_match_candidate (source=PARAM)
  │                    │  bom_param_extraction (L4判定+归一化参数)
  └────────────────────┘
```

### 1.3 P4 范围

| 包含 | 不包含 |
|------|--------|
| L4 配置实体/Mapper（ProfileDO, HintDO, AttrUnitPairDO, ValueAliasDO） | Jev 决策服务集成（P5+，待 starter MaterialClassifier 就绪） |
| `material_param_norm` 表 + 实体 + Flyway V4 | material_param_norm 夜间刷新调度（P5+，P4 只建表+Seed 机制） |
| MaterialClassifier 接口 + LLM 实现（降级路径） | 确定性正则参数抽取全覆盖（P4 覆盖核心模式，P5 扩展） |
| L4 候选生成（位号前缀/关键词 → hint） | 候选裁决 ADJUDICATING 步骤（P5，当等价组得分接近时） |
| 参数抽取（确定性正则 + LLM 兜底） | 交叉校验（P5，L1~3 命中行的参数反向验证） |
| 候选查询（硬约束 SQL） + 评分 + 等价组 | 风险分级增强（P5） |
| Level4ParamMatcher 编排 | 审核工作簿中的参数对照展示（P6） |
| MATCHING_PARAM 步骤 | 前端参数匹配结果展示 |
| MatchingDetStepHandler 条件路由增强 | |
| bom_param_extraction 写入 | |
| 单元测试 + 集成测试 | |

---

## 二、现有代码分析

### 2.1 已有基础设施

| 组件 | 状态 | 文件 |
|------|------|------|
| `BomParamExtractionDO` | ✅ P0 已创建 | `domain/entity/BomParamExtractionDO.java` |
| `BomParamExtractionMapper` | ✅ P0 已创建 | `mapper/BomParamExtractionMapper.java` |
| `bom_param_extraction` DDL | ✅ V1 迁移 | `V1__init_agent_core_tables.sql` |
| `BomMatchCandidateDO` | ✅ P0 已创建 | `domain/entity/BomMatchCandidateDO.java` |
| `BomMatchCandidateMapper` | ✅ P0 已创建 | `mapper/BomMatchCandidateMapper.java` |
| `BomMatchResultDO` | ✅ P3 扩展（+4 冗余字段） | `domain/entity/BomMatchResultDO.java` |
| L4 配置表 DDL | ✅ V2 迁移 | `V2__l4_config_tables.sql`（6 张表） |
| L4 配置表实体/Mapper | ❌ 未创建 | 需新建 4 个 DO + 4 个 Mapper |
| `material_param_norm` 表 | ❌ 未创建 | 需 V4 迁移 |
| `MatchSource.PARAM` | ✅ P0 定义 | `domain/enums/MatchSource.java`（priority=7） |
| `LlmNode.L4_PARAM` | ✅ P0 定义 | `domain/enums/LlmNode.java` |
| `BomModelGateway` | ✅ P2 已创建 | `llm/BomModelGateway.java` |
| `BomProperties.enableParamMatch` | ✅ P0 配置 | `config/BomProperties.java`（默认 true） |
| `enhance/` 包 | ✅ P3 有 3 个类 | Level0HistoryMatcher / HistorySettler / HistoryInvalidator |

### 2.2 V2 迁移已建的 L4 配置表

```sql
-- bom_l4_match_profile  → L4 参数匹配策略（level4_code PK, hard_attrs, soft_attrs, soft_weights）
-- bom_l4_hint           → 位号前缀/关键词 → L4 候选（hint_type, pattern, level4_codes）
-- bom_attr_unit_pair    → 数值属性配对（value_attr PK, unit_attr, quantity_kind, base_unit）
-- bom_value_alias       → 属性取值别名（attribute_code, alias → canonical）
-- bom_mpn_suffix_rule   → MPN 后缀规则（P5 使用）
-- bom_mfr_alias         → 制造商别名（P5 使用）
```

### 2.3 状态机现状

```
MATCHING_DET → MATCHING_PARAM（已声明）→ ADJUDICATING → ASSEMBLING → HISTORY_DET → REVIEW_READY
```

P4 需要：
- `WORKER_STEP_HANDLERS` 注册 `MATCHING_PARAM`
- `MatchingDetStepHandler` 路由增强：当 `enableParamMatch=true` 且有 GRAY 行时走 `MATCHING_PARAM`

### 2.4 MaterialClassifier 现状

设计文档要求 `MaterialClassifier` 在 `customer-work-starter` 的 `capability/materialintel/` 包中，
但该包**尚未创建**。P4 采用**接口+本地 LLM 实现**策略：

- 定义 `MaterialClassifier` 接口在 `bom-server`
- 提供 `LlmMaterialClassifier` 实现（用 BomModelGateway 调用 LLM）
- 后续 starter 完善后替换为 Jev 增强实现（向后兼容）

---

## 三、关键设计决策

### 3.1 物料参数数据访问策略

设计文档 §2.6 提出两种方案：(a) 现有服务扩展 API 或 (b) Agent 侧镜像。

**P4 选择方案 (b)：Agent 侧 `material_param_norm` 镜像表**

| 理由 | 说明 |
|------|------|
| 现有服务无参数查询 API | 现有 BOM 匹配服务只支持 L1~3，不提供"按参数查候选"的 API |
| 查询延迟要求 | 参数匹配需要多属性联合查询+评分，本地 SQL 比远程调用延迟更低 |
| 数据量可控 | `material_param_norm` 约 200 万行，单表，索引后查询性能良好 |
| 刷新策略简单 | 夜间全量刷新（写临时表→RENAME），P4 先手动/脚本初始化 |

### 3.2 L4 分类策略（P4 阶段）

P4 使用 LLM 分类（BomModelGateway），不引入 Jev：
- Jev 依赖 `SystemOneClient`（starter typesafe 包），BOM Agent 未引入
- LLM 路径是设计文档的"降级路径"（Jev 不可用时的完整功能路径）
- P5 阶段可引入 Jev 加速

### 3.3 参数抽取分层

```
描述文本 → 确定性正则（P4 覆盖核心模式，~70% 覆盖率）
        → LLM 补全（剩余 ~30%）
```

P4 确定性正则覆盖：
- **数值+单位**：`100nF`, `50V`, `4K7`, `4R7`, `1/4W`, `2.2mΩ`
- **SI 前缀**：p/n/u/μ/m/k/K/M/G
- **封装**：纯数字 3 位补 0（`805→0805`）
- **公差**：`±1%→F`, `±5%→J`, `±10%→K`, `±20%→M`
- **温度特性**：`X7R`, `X5R`, `C0G/NP0`, `Y5V` 直接匹配

### 3.4 评分公式

```
base_score = 60（硬约束全一致）
           + 30 × Σ(w_i × match_i) / Σ(w_i)    -- 软约束加权
           + 10 × [客户给了制造商 且 mfr_match]

match_i:  一致=1,  物料侧缺失=0.5,  不一致=0
客户未提供任何软属性时，软约束项按 0.5 计（= 15 分）
```

### 3.5 等价组

可比属性（硬+软）取值完全相同的候选归为一个等价组。
组内按来源优先级排序选代表。
"候选接近"只比较不同等价组的最高分（P5 裁决阶段使用）。

---

## 四、任务分解

### Task 1：L4 配置实体 + Mapper

**目标**：为 V2 迁移已建的 4 张 L4 配置表创建 DO 和 Mapper。

**新建文件**（8 个）：

| 文件 | 说明 |
|------|------|
| `domain/entity/BomL4MatchProfileDO.java` | L4 参数匹配策略（PK=level4_code） |
| `domain/entity/BomL4HintDO.java` | 位号前缀/关键词到 L4 候选 |
| `domain/entity/BomAttrUnitPairDO.java` | 数值属性+单位配对（PK=value_attr） |
| `domain/entity/BomValueAliasDO.java` | 属性取值别名 |
| `mapper/BomL4MatchProfileMapper.java` | |
| `mapper/BomL4HintMapper.java` | |
| `mapper/BomAttrUnitPairMapper.java` | |
| `mapper/BomValueAliasMapper.java` | |

**BomL4MatchProfileDO 关键字段**：
```java
@TableId(type = IdType.INPUT)  // level4_code 是业务主键
private String level4Code;
private Boolean enabled;
private String hardAttrs;      // JSON 数组: ["capacity","voltage","encapsulation"]
private String softAttrs;      // JSON 数组: ["tolerance","temperatureCharacteristic"]
private String softWeights;    // JSON 对象: {"tolerance":0.3, "temperatureCharacteristic":0.2}
private String source;         // AUTO / MANUAL
private String note;
```

**BomL4HintDO 关键字段**：
```java
private Long id;
private String hintType;       // PREFIX / KEYWORD
private String pattern;        // 前缀如 "R"，关键词如 "(?i)\\bMLCC\\b|陶瓷电容"
private String level4Codes;    // JSON 数组: ["11060201","11060203"]
private Integer priority;
```

**验收标准**：
- [ ] 4 个 DO 对应 V2 建表的列名和类型
- [ ] 4 个 Mapper 继承 BaseMapper
- [ ] 编译通过

---

### Task 2：material_param_norm 表 + 实体 + Flyway V4

**目标**：创建物料归一化参数镜像表，支持候选查询。

**新建文件**：
- `db/migration/V4__material_param_norm.sql`
- `domain/entity/MaterialParamNormDO.java`
- `mapper/MaterialParamNormMapper.java`

**Flyway V4 迁移**：
```sql
-- 物料归一化参数（夜间刷新，P4 建表 + 手动初始化，P5 自动刷新）
CREATE TABLE material_param_norm (
  material_code  VARCHAR(32) NOT NULL,
  level4_code    VARCHAR(16) NOT NULL,
  attribute_code VARCHAR(64) NOT NULL COMMENT '逻辑属性（单位已并入数值属性）',
  norm_text      VARCHAR(255) DEFAULT NULL,
  norm_number    DECIMAL(30,12) DEFAULT NULL COMMENT '换算到基准单位',
  source         VARCHAR(12) NOT NULL COMMENT 'ATTR / DESC_PARSE / LLM_BACKFILL',
  PRIMARY KEY (material_code, attribute_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料归一化参数（夜间刷新镜像）';

CREATE INDEX idx_param_l4_attr_text ON material_param_norm (level4_code, attribute_code, norm_text);
CREATE INDEX idx_param_l4_attr_num  ON material_param_norm (level4_code, attribute_code, norm_number);

-- 物料主数据镜像（候选查询需要状态筛选 + 部门前缀）
CREATE TABLE material_master_mirror (
  material_code VARCHAR(32) PRIMARY KEY,
  material_name VARCHAR(255) DEFAULT NULL,
  status        VARCHAR(8) NOT NULL COMMENT 'AP / CA / NA / YF / ...',
  level4_code   VARCHAR(16) DEFAULT NULL,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  manufacturer_name VARCHAR(255) DEFAULT NULL,
  refreshed_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料主数据镜像（夜间刷新，候选查询筛选用）';

CREATE INDEX idx_master_status ON material_master_mirror (status, material_code);
CREATE INDEX idx_master_l4 ON material_master_mirror (level4_code);
```

**验收标准**：
- [ ] V4 迁移脚本语法正确
- [ ] DO 对齐表结构（联合主键用 `@TableId(type = IdType.INPUT)` + 业务层管理）
- [ ] Mapper 继承 BaseMapper
- [ ] 编译通过

---

### Task 3：MaterialClassifier 接口 + LLM 实现

**目标**：定义分类服务抽象，提供 LLM 降级实现。

**新建文件**：
- `enhance/param/MaterialClassifier.java`（接口）
- `enhance/param/ClassificationResult.java`（结果 DTO）
- `enhance/param/LlmMaterialClassifier.java`（LLM 实现）
- `resources/prompts/l4_classify/v1.md`（分类 Prompt 模板）

**MaterialClassifier 接口**：
```java
public interface MaterialClassifier {
    /**
     * 批量分类 + 参数抽取。
     *
     * @param requests 每条包含：描述、封装、L4 候选列表
     * @return 分类结果（level4Code + confidence + normAttrs）
     */
    List<ClassificationResult> classifyBatch(List<ClassificationRequest> requests);
}
```

**ClassificationRequest**：
```java
@Data
@Builder
public class ClassificationRequest {
    private String extRowId;      // 行标识（透传）
    private String description;   // 描述 + 封装拼接
    private String wrapper;       // 封装单独传入
    private String custMaterialName;  // 客户物料名称
    private Map<String, String> l4Candidates;  // code → name，≤10 个
}
```

**ClassificationResult**：
```java
@Data
@Builder
public class ClassificationResult {
    private String extRowId;
    private String level4Code;         // "none" 表示无法分类
    private double l4Confidence;       // 0~1
    private boolean isComponent;       // 是否为元器件
    private String classificationSource; // LLM / JEV / DETERMINISTIC
    /** 归一化后的属性：attr_code → {value, unit, sourceText, extractionMethod} */
    private Map<String, NormAttr> normAttrs;
    /** 缺失的硬约束属性 */
    private List<String> missingHard;
}
```

**LlmMaterialClassifier 实现要点**：
- 使用 `BomModelGateway.chat()` 调用 LLM
- Prompt 包含：L4 候选列表 + 属性 schema + 描述文本
- 一次调用同时完成分类 + 参数抽取（减少调用次数）
- JSON 结构化输出，服务端校验
- 批量处理：每批 20 条（与设计文档 §6.4 一致）
- 分类失败/非元器件时 `level4Code = "none"`

**Prompt v1 结构**：
```markdown
# L4 物料分类 + 参数抽取

## 任务
1. 判断该物料属于以下哪个产品类别
2. 从描述中提取结构化参数

## L4 候选
{{l4_candidates}}

## 属性 Schema（由 L4 决定）
{{attribute_schema}}

## 物料行
{{items}}

## 输出格式
{
  "items": [
    {
      "key_id": "...",
      "level4_code": "11060201",
      "l4_confidence": 0.95,
      "not_a_component": false,
      "attributes": {
        "capacity": {"value": "100", "unit": "nF", "source_text": "100nF"},
        ...
      }
    }
  ]
}

## 规则
- 只抽取描述中明确出现的信息，不推测
- 无法判断 L4 时 level4_code 为 "none"
- 描述明显不是元器件时 not_a_component 为 true
```

**验收标准**：
- [ ] 接口定义清晰，方便后续替换 Jev 实现
- [ ] LLM 实现调用 BomModelGateway，解析 JSON 输出
- [ ] 非元器件检测：`not_a_component = true` → `level4Code = "none"`
- [ ] 分类置信度 < 0.5 时视为未分类
- [ ] 写入 `bom_llm_call` 记录

---

### Task 4：L4CandidateResolver（位号前缀/关键词 → L4 候选）

**目标**：从 `bom_l4_hint` 表生成每行的 L4 候选列表。

**新建文件**：`enhance/param/L4CandidateResolver.java`

**核心逻辑**（对齐设计文档 §7.8）：
```java
/**
 * 从位号前缀和描述关键词中生成 L4 候选列表。
 *
 * 1. 位号前缀命中 bom_l4_hint(PREFIX) → 集合 A
 * 2. 描述+名称+封装命中 bom_l4_hint(KEYWORD) → 集合 B
 * 3. 候选 = A ∩ B（非空时），否则 A ∪ B
 * 4. 按优先级取前 10
 * 5. 为空时取该位号前缀下物料数最多的 10 个 L4
 */
public Map<String, String> resolve(String designatorPrefix, String description,
        String custMaterialName, String wrapper)
```

**位号前缀提取**：
```java
// 从位号(tagNum)提取前缀：R1→R, C10→C, U5→U, LED1→LED
static String extractDesignatorPrefix(String tagNum) {
    if (tagNum == null) return null;
    Matcher m = Pattern.compile("^([A-Za-z]+)").matcher(tagNum.strip());
    return m.find() ? m.group(1).toUpperCase() : null;
}
```

**验收标准**：
- [ ] PREFIX hint：`R` → 电阻类 L4 集合
- [ ] KEYWORD hint：正则匹配 `(?i)\bMLCC\b|陶瓷电容`
- [ ] 交集优先，回退并集
- [ ] 最多 10 个候选
- [ ] 候选中 `enabled=false` 的 L4 仍保留（传给分类判定，判定后检查）

---

### Task 5：ParameterExtractor（确定性正则 + LLM 兜底）

**目标**：从物料描述中提取归一化参数。

**新建文件**：`enhance/param/ParameterExtractor.java`

**分层策略**：
1. **确定性正则**（优先）：已知 L4 → 属性 schema → 正则解析
2. **LLM 补全**（兜底）：确定性未覆盖的属性，调 LLM 补全

**确定性正则 P4 覆盖范围**：

| 类型 | 模式 | 示例 |
|------|------|------|
| 数值+单位 | `(\d+\.?\d*)\s*(pF\|nF\|uF\|μF\|mF\|F)` | `100nF` → 100 nF |
| SI 前缀 | p/n/u/μ/m/k/K/M/G + 基准单位 | `4.7kΩ` → 4700 Ω |
| R/K/M 小数点 | `(\d+)[RKM](\d+)` | `4K7` → 4.7 kΩ |
| 电压 | `(\d+\.?\d*)\s*(mV\|V\|kV)` | `50V` → 50 V |
| 功率 | `(\d+/\d+)\s*W` 或 `(\d+\.?\d*)\s*(mW\|W)` | `1/4W` → 0.25 W |
| 封装 | 3 位纯数字补 0；4 位公制/英制 | `805` → `0805` |
| 公差 | `±(\d+)%` → 字母代码 | `±10%` → `K` |
| 温度特性 | 直接匹配已知编码 | `X7R`, `C0G`, `NP0` |

**归一化方法**（依赖 `bom_attr_unit_pair`）：
```java
/**
 * 将抽取的值归一化到基准单位。
 * 如：100nF → norm_number = 1e-7 (F), 50V → 50 (V)
 */
NormAttr normalize(String attrCode, String rawValue, String rawUnit) {
    BomAttrUnitPairDO pair = pairMap.get(attrCode);
    double baseValue = convertToBaseUnit(rawValue, rawUnit, pair.getBaseUnit());
    return NormAttr.of(rawValue, rawUnit, baseValue, pair.getBaseUnit(), "REGEX");
}
```

**验收标准**：
- [ ] `100nF` → {norm_number: 1e-7, norm_text: null}
- [ ] `4K7` → {norm_number: 4700, unit: "Ω"}
- [ ] `1/4W` → {norm_number: 0.25, unit: "W"}
- [ ] `805` → {norm_text: "0805"}
- [ ] `±10%` → {norm_text: "K"}（通过 bom_value_alias）
- [ ] 确定性未解析的属性调用 LLM 补全

---

### Task 6：ParamCandidateQuery（硬约束 SQL 查询）

**目标**：按 L4 + 硬约束参数在 `material_param_norm` 中查询候选物料。

**新建文件**：`enhance/param/ParamCandidateQuery.java`

**核心 SQL 逻辑**（对齐设计文档 §7.8）：
```java
/**
 * 查询硬约束全匹配的候选物料。
 *
 * SQL 等效：
 *   SELECT p.material_code
 *   FROM material_param_norm p
 *   JOIN material_master_mirror m ON m.material_code = p.material_code
 *   WHERE p.level4_code = :l4
 *     AND m.status IN (:statuses)
 *     AND LEFT(m.material_code, 2) = :deptPrefix
 *     AND <对每个硬约束属性做 JOIN 匹配>
 *   GROUP BY p.material_code
 *   HAVING COUNT(DISTINCT p.attribute_code) = :hardCount
 *   LIMIT 500
 */
List<ParamCandidate> queryByHardConstraints(
    String level4Code,
    List<NormAttr> hardAttrs,
    List<String> allowedStatuses,
    String deptPrefix);
```

**匹配规则**：
- 数值属性：`norm_number BETWEEN value * (1 - 1e-6) AND value * (1 + 1e-6)`（浮点容差）
- 文本属性：`norm_text = :text`（精确匹配）
- 客户缺失某个硬约束：放宽查询但结果标记 `MISSING_HARD`

**实现方式**：MyBatis-Plus 动态构建 SQL（硬约束数量动态变化，不适合固定 Wrapper），
使用 `@Select` 注解或 XML Mapper。

**验收标准**：
- [ ] 硬约束全匹配才返回（HAVING COUNT）
- [ ] 物料状态筛选（IN :statuses）
- [ ] 部门前缀筛选（LEFT 2 位）
- [ ] 数值容差 1e-6
- [ ] LIMIT 500
- [ ] 客户缺失硬约束时：放宽+标记

---

### Task 7：ParamScorer（评分 + 等价组）

**目标**：对候选物料评分，分配等价组。

**新建文件**：`enhance/param/ParamScorer.java`

**评分逻辑**：
```java
/**
 * 评分公式：
 *   base_score = 60（硬约束全一致）
 *              + 30 × Σ(w_i × match_i) / Σ(w_i)   -- 软约束
 *              + 10 × [制造商一致]
 *
 * match_i: 一致=1, 物料侧缺失=0.5, 不一致=0
 * 客户未提供任何软属性时，软约束项 = 0.5（即 15 分）
 */
ScoredCandidate score(ParamCandidate candidate,
    Map<String, NormAttr> customerAttrs,
    BomL4MatchProfileDO profile,
    String customerMfr);
```

**等价组分配**：
```java
/**
 * 可比属性（硬+软）取值完全相同的候选归为同一等价组。
 * 等价组编号从 1 开始，按最高分降序排列。
 */
List<ScoredCandidate> assignEquivGroups(List<ScoredCandidate> candidates,
    BomL4MatchProfileDO profile);
```

**attr_diff 生成**（写入 `bom_match_candidate.attr_diff`）：
```json
{
  "capacity":    {"customer": "100nF", "material": "100nF", "match": "EXACT"},
  "voltage":     {"customer": "50V",   "material": "50V",   "match": "EXACT"},
  "tolerance":   {"customer": "K",     "material": "J",     "match": "MISMATCH"},
  "temperature": {"customer": null,    "material": "X7R",   "match": "CUSTOMER_MISSING"}
}
```

**验收标准**：
- [ ] 硬约束全一致 → base_score ≥ 60
- [ ] 软约束加权正确
- [ ] 制造商一致 +10 分
- [ ] 等价组分配：同参数同组
- [ ] attr_diff JSON 包含逐属性对照

---

### Task 8：Level4ParamMatcher（编排器）

**目标**：编排 L4 候选生成 → 分类 → 参数抽取 → 候选查询 → 评分 → 写入。

**新建文件**：`enhance/Level4ParamMatcher.java`

**编排流程**：
```java
public ParamMatchSummary matchFromParams(Long jobId, BomJobDO job) {
    // 1. 查询 GRAY 行（P3 Level 0 之后仍为 GRAY）
    List<BomMatchResultDO> grayResults = getGrayResults(jobId);

    // 2. 对每行：L4 候选生成
    for (BomMatchResultDO result : grayResults) {
        String prefix = extractDesignatorPrefix(result);
        Map<String, String> l4Candidates = l4CandidateResolver.resolve(
            prefix, result.getDescription(), null, result.getWrapper());

        if (l4Candidates.isEmpty()) {
            markSkipped(result, "NO_L4_CANDIDATE");
            continue;
        }

        // 3. 分类 + 参数抽取（批量）
        // 收集到 batch...
    }

    // 4. 批量调用 MaterialClassifier
    List<ClassificationResult> classified = classifier.classifyBatch(batch);

    // 5. 对每个分类结果：
    for (ClassificationResult cr : classified) {
        // 5a. 写入 bom_param_extraction
        writeExtraction(cr);

        // 5b. 检查 L4 是否 enabled
        if (!isProfileEnabled(cr.getLevel4Code())) {
            markSkipped(result, "SKIPPED_NO_PROFILE");
            continue;
        }

        // 5c. 候选查询
        List<ParamCandidate> candidates = candidateQuery.queryByHardConstraints(
            cr.getLevel4Code(), hardAttrs, statuses, deptPrefix);

        // 5d. 评分 + 等价组
        List<ScoredCandidate> scored = paramScorer.scoreAndGroup(
            candidates, cr.getNormAttrs(), profile, customerMfr);

        // 5e. 写入 bom_match_candidate + 更新 bom_match_result
        writeCandidatesAndUpdateResult(result, scored, cr);
    }

    return summary;
}
```

**写入 bom_param_extraction**：
```java
BomParamExtractionDO pe = new BomParamExtractionDO();
pe.setJobId(jobId);
pe.setExtRowId(result.getExtRowId());
pe.setPurpose("MATCH");
pe.setLevel4Code(cr.getLevel4Code());
pe.setL4Confidence(BigDecimal.valueOf(cr.getL4Confidence()));
pe.setRawAttrs(objectMapper.writeValueAsString(cr.getRawAttrs()));
pe.setNormAttrs(objectMapper.writeValueAsString(cr.getNormAttrs()));
pe.setMissingHard(objectMapper.writeValueAsString(cr.getMissingHard()));
pe.setLlmCallId(cr.getLlmCallId());
extractionMapper.insert(pe);
```

**写入 bom_match_candidate**（只取排名第 1 的候选作为结果行）：
```java
// 第 4 级来源：只把排名第 1 的写成结果行，其余放入 alt_candidates
BomMatchCandidateDO candidate = new BomMatchCandidateDO();
candidate.setSource("PARAM");
candidate.setBaseScore(scored.get(0).getScore());
candidate.setEquivGroup(scored.get(0).getEquivGroup());
candidate.setAttrDiff(objectMapper.writeValueAsString(scored.get(0).getAttrDiff()));
// ...

result.setMaterialCode(scored.get(0).getMaterialCode());
result.setSource("PARAM");
result.setMatchStatus(1);
result.setRiskLevel(determineRiskLevel(cr, scored));
// YELLOW: R_PARAM_FULL（全一致无接近组）
// ORANGE: R_PARAM_PARTIAL / R_PARAM_MISSING_HARD / R_PARAM_CLOSE
```

**风险等级判定**（L4 匹配始终 ≥ YELLOW，不能为 GREEN）：
```java
String determineRiskLevel(ClassificationResult cr, List<ScoredCandidate> scored) {
    if (cr.getMissingHard() != null && !cr.getMissingHard().isEmpty())
        return "ORANGE";  // R_PARAM_MISSING_HARD
    if (hasCloseEquivGroups(scored))
        return "ORANGE";  // R_PARAM_CLOSE
    if (hasSoftMismatch(scored.get(0)))
        return "ORANGE";  // R_PARAM_PARTIAL
    return "YELLOW";      // R_PARAM_FULL（最好情况也是黄色）
}
```

**返回值**：
```java
@Data
public static class ParamMatchSummary {
    private int totalGrayRows;        // 进入 L4 的 GRAY 行数
    private int classifiedRows;       // 成功分类的行数
    private int notComponentRows;     // 非元器件行数
    private int noProfileRows;        // L4 无 profile 的行数
    private int matchedRows;          // 成功匹配（有候选）的行数
    private int yellowRows;           // YELLOW 行数
    private int orangeRows;           // ORANGE 行数
    private int remainGrayRows;       // 仍为 GRAY 的行数
}
```

**验收标准**：
- [ ] GRAY 行走完整 L4 流程
- [ ] bom_param_extraction 写入正确
- [ ] bom_match_candidate 写入（source=PARAM）
- [ ] bom_match_result 更新（YELLOW/ORANGE）
- [ ] 非元器件行标记跳过
- [ ] L4 profile 未启用时标记 SKIPPED_NO_PROFILE
- [ ] alt_candidates 存储备选

---

### Task 9：MatchingParamStepHandler（管道步骤）

**目标**：MATCHING_PARAM 步骤的管道处理器。

**新建文件**：`pipeline/steps/MatchingParamStepHandler.java`

**处理逻辑**：
```java
@Override
public StepResult execute(BomJobDO job) {
    ParamMatchSummary summary = level4ParamMatcher.matchFromParams(
        job.getId(), job);

    // 更新 progress
    progress.put("paramMatch", Map.of(
        "totalGray", summary.getTotalGrayRows(),
        "classified", summary.getClassifiedRows(),
        "notComponent", summary.getNotComponentRows(),
        "noProfile", summary.getNoProfileRows(),
        "matched", summary.getMatchedRows(),
        "yellow", summary.getYellowRows(),
        "orange", summary.getOrangeRows(),
        "remainGray", summary.getRemainGrayRows()
    ));

    // 更新 stats
    stats.put("paramMatchedRows", summary.getMatchedRows());
    stats.put("yellowRows", previousYellow + summary.getYellowRows());
    stats.put("orangeRows", summary.getOrangeRows());
    stats.put("grayRows", previousGray - summary.getMatchedRows());

    // P4 不实现 ADJUDICATING，直接到 ASSEMBLING
    // P5 增加裁决判断
    return StepResult.success("ASSEMBLING");
}
```

**验收标准**：
- [ ] 更新 job.progress 和 job.stats
- [ ] 无 GRAY 行时快速跳过
- [ ] 返回 "ASSEMBLING"（P5 增加裁决路由）

---

### Task 10：MatchingDetStepHandler 路由增强 + 状态机注册

**目标**：
1. `MatchingDetStepHandler` 条件路由：有 GRAY 行且 `enableParamMatch=true` → `MATCHING_PARAM`
2. `BomJobStateMachine.WORKER_STEP_HANDLERS` 注册 `MATCHING_PARAM`

**修改文件**：
- `pipeline/steps/MatchingDetStepHandler.java`（路由变更）
- `pipeline/BomJobStateMachine.java`（WORKER_STEP_HANDLERS 新增）

**MatchingDetStepHandler 变更**：
```java
// 原来：return StepResult.success("ASSEMBLING");
// P4 改为：
boolean hasGray = unmatchedRows > 0;
boolean paramEnabled = bomProperties.isEnableParamMatch();
if (hasGray && paramEnabled) {
    return StepResult.success("MATCHING_PARAM");
} else {
    return StepResult.success("ASSEMBLING");
}
```

**BomJobStateMachine 变更**：
```java
// WORKER_STEP_HANDLERS 新增：
"MATCHING_PARAM",    "matchingParamStepHandler"
```

> **注意**：`Map.of()` 在 P3 后已有 5 个 entry（PARSING, MAPPING, MATCHING_DET, ASSEMBLING, HISTORY_DET），
> 加上 MATCHING_PARAM 变为 6 个，仍在 `Map.of()` 10 参数限制内。

**验收标准**：
- [ ] 有 GRAY 行 + enableParamMatch=true → `MATCHING_PARAM`
- [ ] 无 GRAY 行或 disabled → 仍 `ASSEMBLING`
- [ ] `isWorkerStep("MATCHING_PARAM")` 返回 true
- [ ] `canTransition("MATCHING_DET", "MATCHING_PARAM")` 返回 true（已有）

---

### Task 11：单元测试

**新建文件**：
- `test/.../enhance/param/L4CandidateResolverTest.java`
- `test/.../enhance/param/ParameterExtractorTest.java`
- `test/.../enhance/param/ParamCandidateQueryTest.java`
- `test/.../enhance/param/ParamScorerTest.java`
- `test/.../enhance/Level4ParamMatcherTest.java`

**L4CandidateResolverTest**（6 个用例）：
1. `prefixOnly_returnsHintSet` — 位号前缀 `R` → 电阻类 L4
2. `keywordOnly_returnsHintSet` — 描述 `陶瓷电容` → MLCC 相关 L4
3. `intersectWhenBothNonEmpty` — prefix ∩ keyword
4. `unionWhenIntersectEmpty` — 交集为空时用并集
5. `maxTenCandidates` — 超过 10 个截断
6. `extractDesignatorPrefix` — R1→R, C10→C, LED3→LED, null→null

**ParameterExtractorTest**（12 个用例）：
1. `capacitance_100nF` → norm_number = 1e-7 F
2. `capacitance_4p7` → 4.7 pF
3. `resistance_4K7` → 4700 Ω
4. `resistance_4R7` → 4.7 Ω
5. `voltage_50V` → 50 V
6. `power_quarter_W` → 0.25 W（`1/4W`）
7. `siPrefix_uF` → 1e-6 F
8. `encapsulation_805_padded` → `0805`
9. `tolerance_percent_to_code` → `±10%` → `K`
10. `tempCharacteristic_direct` → `X7R`
11. `multipleAttrs_singleDescription` — 完整描述提取多属性
12. `unknownFormat_returnsEmpty` — 无法识别时返回空

**ParamScorerTest**（8 个用例）：
1. `allHardMatch_base60` — 硬约束全一致 → 60 分
2. `softMatch_weighted` — 软约束加权分
3. `mfrMatch_plus10` — 制造商一致 +10
4. `softMissing_half` — 物料侧缺失 → 0.5
5. `softMismatch_zero` — 不一致 → 0
6. `noSoftAttrs_halfScore` — 客户无软属性 → 15 分
7. `equivGroup_sameParams_sameGroup` — 参数相同 → 同组
8. `equivGroup_diffParams_diffGroup` — 参数不同 → 不同组

**Level4ParamMatcherTest**（8 个用例）：
1. `grayRow_classified_matched` — 完整 L4 流程 → candidate + result 更新
2. `notComponent_skipped` — 非元器件 → 跳过
3. `noProfile_skipped` — L4 未启用 → SKIPPED_NO_PROFILE
4. `noCandidates_remainGray` — 无匹配候选 → 保持 GRAY
5. `missingHard_orange` — 缺失硬约束 → ORANGE
6. `closeGroups_orange` — 等价组接近 → ORANGE
7. `fullMatch_yellow` — 完全匹配 → YELLOW（L4 最好也是 YELLOW）
8. `summaryStatistics` — 返回统计正确

---

### Task 12：集成测试

**新建文件**：`test/.../enhance/param/Level4ParamIntegrationTest.java`

**测试内容**（纯 JUnit + Mockito）：
1. **状态机路径**：MATCHING_DET → MATCHING_PARAM → ASSEMBLING 合法
2. **路由条件**：有 GRAY 行 + enableParamMatch → MATCHING_PARAM
3. **路由条件**：无 GRAY 行 → ASSEMBLING（跳过）
4. **完整流程验证**：L4 候选 → 分类 → 参数抽取 → 候选查询 → 评分 → 写入
5. **SI 换算一致性**：100nF = 0.1μF = 0.0001mF
6. **P3 兼容性**：P4 步骤不影响 P3 Level 0 历史匹配（HISTORY_DET 在 ASSEMBLING 之后）

---

### Task 13：编译验证 + 全量测试 + 提交

- [ ] `mvn compile -pl customer-bom-server -am -q`
- [ ] 运行 P4 新增测试
- [ ] 运行 P1/P2/P3 回归测试确保无破坏
- [ ] git commit

---

## 五、文件变更清单

| 操作 | 文件 | 说明 |
|------|------|------|
| 新建 | `domain/entity/BomL4MatchProfileDO.java` | L4 策略实体 |
| 新建 | `domain/entity/BomL4HintDO.java` | L4 Hint 实体 |
| 新建 | `domain/entity/BomAttrUnitPairDO.java` | 属性单位配对实体 |
| 新建 | `domain/entity/BomValueAliasDO.java` | 取值别名实体 |
| 新建 | `domain/entity/MaterialParamNormDO.java` | 物料归一化参数实体 |
| 新建 | `domain/entity/MaterialMasterMirrorDO.java` | 物料主数据镜像实体 |
| 新建 | `mapper/BomL4MatchProfileMapper.java` | |
| 新建 | `mapper/BomL4HintMapper.java` | |
| 新建 | `mapper/BomAttrUnitPairMapper.java` | |
| 新建 | `mapper/BomValueAliasMapper.java` | |
| 新建 | `mapper/MaterialParamNormMapper.java` | |
| 新建 | `mapper/MaterialMasterMirrorMapper.java` | |
| 新建 | `db/migration/V4__material_param_norm.sql` | 物料参数镜像 + 主数据镜像 |
| 新建 | `enhance/param/MaterialClassifier.java` | 分类服务接口 |
| 新建 | `enhance/param/ClassificationRequest.java` | 分类请求 DTO |
| 新建 | `enhance/param/ClassificationResult.java` | 分类结果 DTO |
| 新建 | `enhance/param/NormAttr.java` | 归一化属性 DTO |
| 新建 | `enhance/param/LlmMaterialClassifier.java` | LLM 实现 |
| 新建 | `enhance/param/L4CandidateResolver.java` | L4 候选生成 |
| 新建 | `enhance/param/ParameterExtractor.java` | 参数抽取（正则+LLM） |
| 新建 | `enhance/param/ParamCandidateQuery.java` | 候选 SQL 查询 |
| 新建 | `enhance/param/ParamScorer.java` | 评分+等价组 |
| 新建 | `enhance/param/ScoredCandidate.java` | 评分候选 DTO |
| 新建 | `enhance/Level4ParamMatcher.java` | L4 编排器 |
| 新建 | `pipeline/steps/MatchingParamStepHandler.java` | MATCHING_PARAM 步骤 |
| 新建 | `resources/prompts/l4_classify/v1.md` | L4 分类+抽取 Prompt |
| 修改 | `pipeline/steps/MatchingDetStepHandler.java` | 条件路由增强 |
| 修改 | `pipeline/BomJobStateMachine.java` | WORKER_STEP_HANDLERS 注册 |
| 新建 | `test/.../enhance/param/L4CandidateResolverTest.java` | 6 用例 |
| 新建 | `test/.../enhance/param/ParameterExtractorTest.java` | 12 用例 |
| 新建 | `test/.../enhance/param/ParamScorerTest.java` | 8 用例 |
| 新建 | `test/.../enhance/Level4ParamMatcherTest.java` | 8 用例 |
| 新建 | `test/.../enhance/param/Level4ParamIntegrationTest.java` | 6 用例 |

**新建文件**：~30 个（源码 ~20 + 测试 5 + 迁移 1 + Prompt 1 + DTO 3）
**修改文件**：2 个

---

## 六、关键设计决策汇总

### 6.1 MaterialClassifier 策略

| 阶段 | 分类实现 | 参数抽取 | 延迟 | 说明 |
|------|---------|---------|------|------|
| **P4（当前）** | LLM（BomModelGateway） | 确定性正则 + LLM 兜底 | ~1s/行 | 完整功能，降级路径 |
| P5+ | Jev Choice（通过 starter MaterialClassifier） | 确定性正则 + LLM 兜底 | ~100ms/行 | 引入 Jev 加速分类 |

**P4 → P5 升级路径**：
1. starter `capability/materialintel/` 实现 `MaterialClassifier` 接口（含 Jev 路径）
2. BOM Agent 注入 starter 实现替换 `LlmMaterialClassifier`
3. `LlmMaterialClassifier` 保留为 Jev 熔断时的降级路径

### 6.2 material_param_norm 初始化

P4 只建表，不实现自动夜间刷新。初始化策略：

1. **手动导入**：从现有匹配服务数据库导出物料属性，经归一化后插入
2. **SQL 脚本**：提供 `seed_material_param_norm.sql` 模板（不在 Flyway 中，手动执行）
3. **P5 自动刷新**：写入临时表 → 建索引 → RENAME 换表

### 6.3 L4 匹配结果的风险等级

L4 参数匹配结果**始终 ≥ YELLOW**，不会是 GREEN：

| 条件 | 风险等级 | 原因代码 |
|------|---------|---------|
| 硬约束全一致 + 软约束全一致 + 无接近等价组 | **YELLOW** | `R_PARAM_FULL` |
| 软约束有不一致或物料侧缺失 | **ORANGE** | `R_PARAM_PARTIAL` |
| 客户缺少硬约束属性 | **ORANGE** | `R_PARAM_MISSING_HARD` |
| 存在得分接近的其他等价组（差 < 10 分） | **ORANGE** | `R_PARAM_CLOSE` |
| 分类失败 / 非元器件 | 保持 **GRAY** | `R_L4_FAILED` / `R_NOT_COMPONENT` |

### 6.4 批量处理策略

分类+参数抽取使用 LLM 批量调用：
- **批大小**：20 条/批（设计文档 §6.4）
- **并发**：单任务最多 3 个 LLM 批次并发（`perJobLlmLimit`）
- **P4 简化**：单线程串行批处理（MATCHING_PARAM 是单步骤）
- **P5 增强**：分批投递 task，并行处理（`BomTaskQueue` 扇出/扇入）

---

## 七、风险与备注

| 风险 | 影响 | 缓解 |
|------|------|------|
| `material_param_norm` 表为空 | P4 L4 匹配无候选 | 提供导入脚本模板，手动初始化 |
| L4 配置表（hint/profile）为空 | 无 L4 候选生成 | 提供 seed SQL 模板（位号前缀映射、核心电容/电阻 L4 策略） |
| LLM 分类延迟 ~1s/行 | 大 BOM（1000+行）匹配慢 | P5 引入 Jev 加速；P4 可通过 `enableParamMatch=false` 禁用 |
| 确定性正则覆盖率有限（~70%） | 部分参数需要 LLM 补全 | P5 扩展正则模式库 |
| 评分公式可能需要调优 | 候选排序不够精确 | 权重可通过 `bom_l4_match_profile.soft_weights` 调整 |
| Jev 未集成 | 无法验证 Jev 路径 | P4 LLM 路径是设计文档的合法降级路径，功能完整 |

---

## 八、依赖关系

```
P1 编排 MVP（✅）
  │
  ├─ P2 AI 列映射（✅）
  │
  ├─ P3 Level 0 历史（✅）
  │
  └─ P4 Level 4 参数（本计划）
       │
       └─ P5 增强层：交叉校验 + MPN 归一化 + 风险分级 + Jev 升级 + 裁决
            │
            └─ P6 审核与输出
```

- **P4 依赖 P1**：状态机、MATCHING_DET 步骤、bom_match_result 表
- **P4 不依赖 P3**：P3 的 HISTORY_DET 在 ASSEMBLING 之后，P4 的 MATCHING_PARAM 在 ASSEMBLING 之前
- **P5 依赖 P4**：交叉校验复用参数抽取；Jev 升级替换 LlmMaterialClassifier；裁决需要等价组
