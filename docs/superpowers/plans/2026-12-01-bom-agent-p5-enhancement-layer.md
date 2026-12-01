# P5 增强层 — 实施计划

- **日期**：2026-12-01
- **前置**：P3 Level 0 历史（✅ `a52123a0`）、P4 Level 4 参数（✅ `a7b895e2`）
- **设计来源**：`BomConversion/BOM转换Agent详细设计.md` V3.3 §7.9–§7.10 + 实施规格 §1/§7
- **状态**：📝 计划

---

## 一、背景与目标

### 1.1 什么是 P5 增强层

P1~P4 建立了从上传→解析→映射→确定性匹配→L0 历史→L4 参数的完整数据管道。
但管道的三个能力仍为空缺：

1. **MPN 归一化增强**（`MpnNormEnhancer`）——对客户 MPN 做后缀清理/制造商别名归一，
   让 L0 历史匹配和确定性匹配的命中率更高。
2. **交叉校验**（`CrossValidator`）——对 L1~3 已命中的 GREEN 行，用 L4 参数反向验证
   匹配结果的合理性，检测"编码匹配了但参数不一致"的隐性错误。
3. **风险分级**（`RiskGrader`）——把散落在各步骤中的 `riskLevel` 判定收敛为统一引擎，
   新增 RED 级（交叉校验发现参数冲突）和综合风险原因码，为 P6 审核工作簿做准备。

### 1.2 核心流程

```
  ASSEMBLING → HISTORY_DET → ⟦P5 新增⟧ → REVIEW_READY

  P5 在 HISTORY_DET 之后、REVIEW_READY 之前插入两个新步骤：

  HISTORY_DET
      │
      ▼
  ┌──────────────────┐
  │ CROSS_CHECK       │  ← 新步骤：对 GREEN 行参数反向验证
  │ (CrossValidator)  │     → 不一致则 risk → RED/ORANGE + 原因码
  └────────┬─────────┘
           │
  ┌────────▼─────────┐
  │ RISK_GRADING      │  ← 新步骤：统一风险分级 + 汇总
  │ (RiskGrader)      │     → 收敛所有 reason_codes → 最终 risk_level
  └────────┬─────────┘
           │
           ▼
     REVIEW_READY
```

MPN 归一化不作为独立管道步骤，而是在 **MATCHING_DET 之前和 HISTORY_DET 时** 预处理:
- `Level0HistoryMatcher.normalizeMpn()` 升级为 `MpnNormEnhancer.normalize()`
- 确定性匹配服务调用前的 MPN 预清理（写入 `bom_match_result.mpn_norm`）

### 1.3 P5 范围

| 包含 | 不包含 |
|------|--------|
| `MpnNormEnhancer`：后缀规则 + 制造商别名归一 | MPN 后缀规则的管理 UI（admin 端） |
| `CrossValidator`：GREEN 行参数反向验证 | Jev 决策服务集成（MaterialClassifier 接口已留好） |
| `RiskGrader`：统一风险引擎 + 原因码枚举 | 审核工作簿导出（P6） |
| `CROSS_CHECK` 管道步骤 + StepHandler | 前端风险展示 |
| `RISK_GRADING` 管道步骤 + StepHandler | material_param_norm 夜间自动刷新 |
| 状态机扩展 + 路由修改 | ADJUDICATING 步骤（等价组裁决，低优先级） |
| Flyway V5：`bom_match_result` 新增 `mpn_norm` + `cross_check_detail` 列 | |
| `bom_match_result.reason_codes` 追加新原因码 | |
| `BomProperties` 新增 `enableCrossCheck`（已存在）相关子配置 | |
| 单元测试 + 集成测试 | |

---

## 二、现有代码分析

### 2.1 已有基础设施

| 组件 | 状态 | 文件 |
|------|------|------|
| `bom_mpn_suffix_rule` 表 | ✅ V2 迁移已创建 | `V2__l4_config_tables.sql` |
| `bom_mfr_alias` 表 | ✅ V2 迁移已创建 | `V2__l4_config_tables.sql` |
| `BomProperties.enableCrossCheck` | ✅ 已存在（默认 true） | `config/BomProperties.java:84` |
| `BomParamExtractionDO.purpose` | ✅ 支持 `MATCH / CROSS_CHECK` | `V1__init_agent_core_tables.sql:87` |
| `bom_param_extraction` 唯一键 | ✅ `(job_id, ext_row_id, purpose)` | `V1__init_agent_core_tables.sql:96` |
| `RiskLevel` 枚举 | ✅ GREEN/YELLOW/ORANGE/RED/GRAY | `domain/enums/RiskLevel.java` |
| `MatchSource` 枚举 | ✅ 含 MPN_NORM(6) | `domain/enums/MatchSource.java` |
| `Level0HistoryMatcher.normalizeMpn()` | ✅ 简单实现（strip+lower+去空白） | `enhance/Level0HistoryMatcher.java:178` |
| `MaterialClassifier` 接口 | ✅ P4 创建 | `enhance/param/MaterialClassifier.java` |
| `ParameterExtractor` | ✅ P4 创建 | `enhance/param/ParameterExtractor.java` |
| `ParamScorer` | ✅ P4 创建 | `enhance/param/ParamScorer.java` |
| `BomModelGateway.chat()` | ✅ 完整 LLM 调用+记账 | `llm/BomModelGateway.java` |
| `EarlyBomRow.tagNum` | ✅ 位号字段已有 | `client/dto/EarlyBomPageResponse.java:54` |
| `EarlyBomRow.mpnMaterialNoA` | ✅ 客供制造商名称 | `client/dto/EarlyBomPageResponse.java:63` |
| `EarlyBomRow.hetMpn` | ✅ 匹配结果的 MPN | `client/dto/EarlyBomPageResponse.java:82` |
| 状态机 `TRANSITIONS` | ✅ `HISTORY_DET → REVIEW_READY` | `pipeline/BomJobStateMachine.java:43` |

### 2.2 需要新增/修改的组件

| 组件 | 类型 | 包路径 |
|------|------|--------|
| `MpnNormEnhancer` | 新增 | `enhance/MpnNormEnhancer.java` |
| `CrossValidator` | 新增 | `enhance/CrossValidator.java` |
| `RiskGrader` | 新增 | `enhance/RiskGrader.java` |
| `ReasonCode` | 新增枚举 | `domain/enums/ReasonCode.java` |
| `BomMpnSuffixRuleDO` + Mapper | 新增实体 | `domain/entity/` + `mapper/` |
| `BomMfrAliasDO` + Mapper | 新增实体 | `domain/entity/` + `mapper/` |
| `CrossCheckStepHandler` | 新增 | `pipeline/steps/CrossCheckStepHandler.java` |
| `RiskGradingStepHandler` | 新增 | `pipeline/steps/RiskGradingStepHandler.java` |
| Flyway V5 | 新增 | `db/migration/V5__enhancement_layer.sql` |
| `BomMatchResultDO` | 修改 | 新增 `mpnNorm`, `crossCheckDetail` 字段 |
| `BomJobStateMachine` | 修改 | TRANSITIONS + WORKER_STEP_HANDLERS 扩展 |
| `HistoryDetStepHandler` | 修改 | 返回 `CROSS_CHECK` 而非 `REVIEW_READY` |
| `AssemblingStepHandler` | 修改 | convertRow 写入 `mpnNorm` |
| `Level0HistoryMatcher` | 修改 | `normalizeMpn()` 委托 `MpnNormEnhancer` |

### 2.3 相关 DTO/实体字段

**`bom_match_result` 新增列（V5 迁移）**：

| 列 | 类型 | 说明 |
|----|------|------|
| `mpn_norm` | `VARCHAR(255)` | MPN 归一化结果，供 L0 历史 + 交叉校验使用 |
| `cross_check_detail` | `JSON` | 交叉校验结果：`{l4Code, paramMatch, conflicts:[...]}` |
| `cross_check_status` | `VARCHAR(12)` | `PASS / WARN / FAIL / SKIPPED` |

---

## 三、详细任务

---

### Task 1: 实体 + Mapper — BomMpnSuffixRuleDO, BomMfrAliasDO

**Files:**
- Create: `domain/entity/BomMpnSuffixRuleDO.java`
- Create: `domain/entity/BomMfrAliasDO.java`
- Create: `mapper/BomMpnSuffixRuleMapper.java`
- Create: `mapper/BomMfrAliasMapper.java`

**说明：**
`bom_mpn_suffix_rule` 和 `bom_mfr_alias` 表已在 V2 迁移创建，但实体/Mapper 尚未建立。

```java
// BomMpnSuffixRuleDO
@Data @TableName("bom_mpn_suffix_rule")
public class BomMpnSuffixRuleDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String manufacturerCode;   // nullable，null 表示通用规则
    private String suffixRegex;         // 匹配后缀的正则
    private String note;
}

// BomMfrAliasDO
@Data @TableName("bom_mfr_alias")
public class BomMfrAliasDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String aliasName;           // 别名（大写存储）
    private String canonicalName;       // 标准名称
}
```

- [ ] Step 1: 创建 `BomMpnSuffixRuleDO.java`
- [ ] Step 2: 创建 `BomMfrAliasDO.java`
- [ ] Step 3: 创建 `BomMpnSuffixRuleMapper.java`（extends BaseMapper）
- [ ] Step 4: 创建 `BomMfrAliasMapper.java`（extends BaseMapper）

---

### Task 2: ReasonCode 枚举

**Files:**
- Create: `domain/enums/ReasonCode.java`

**说明：**
将 P1~P4 散落在代码中的字符串原因码收敛为类型安全的枚举，新增 P5 交叉校验原因码。

```java
public enum ReasonCode {
    // === L1~3 确定性匹配 ===
    R_MAPPING("编码映射命中", RiskLevel.GREEN),
    R_MPN("MPN 匹配命中", RiskLevel.GREEN),
    R_AVL("AVL 匹配命中", RiskLevel.GREEN),
    UNMATCHED_L123("L1~3 均未命中", RiskLevel.GRAY),

    // === L0 历史 ===
    R_HIST("历史确认：客户物料编码命中", RiskLevel.GREEN),
    R_HIST_MPN("历史确认：MPN 命中", RiskLevel.GREEN),
    R_HIST_DESC("历史确认：描述匹配", RiskLevel.YELLOW),

    // === L4 参数 ===
    R_PARAM_FULL("参数匹配：硬约束全一致", RiskLevel.YELLOW),
    R_PARAM_PARTIAL("参数匹配：软约束有不一致", RiskLevel.ORANGE),
    R_PARAM_MISSING_HARD("参数匹配：缺少硬约束属性", RiskLevel.ORANGE),
    R_PARAM_CLOSE("参数匹配：等价组得分接近", RiskLevel.ORANGE),

    // === P5 交叉校验 ===
    R_CROSS_PASS("交叉校验通过", RiskLevel.GREEN),
    R_CROSS_WARN("交叉校验：软属性偏差", RiskLevel.ORANGE),
    R_CROSS_FAIL("交叉校验：硬属性冲突", RiskLevel.RED),
    R_CROSS_NO_PROFILE("交叉校验：无 L4 配置，跳过", RiskLevel.GREEN),
    R_CROSS_NOT_COMPONENT("交叉校验：非元器件，跳过", RiskLevel.GREEN),

    // === P5 MPN ===
    R_MPN_NORM_SUFFIX("MPN 后缀已清理", RiskLevel.GREEN),
    R_MPN_NORM_MFR("制造商别名已归一", RiskLevel.GREEN),

    // === 通用 ===
    R_NO_MATCH("全级别均未命中", RiskLevel.GRAY);

    private final String description;
    private final RiskLevel defaultRisk;
    // constructor, getters ...
}
```

- [ ] Step 1: 创建 `ReasonCode.java` 枚举，含 `code()` 返回枚举名、`description`、`defaultRisk`
- [ ] Step 2: 枚举值覆盖 P1~P4 现有原因码 + P5 新增的 7 个码

---

### Task 3: MpnNormEnhancer

**Files:**
- Create: `enhance/MpnNormEnhancer.java`

**说明：**
MPN 归一化增强器，替代 `Level0HistoryMatcher.normalizeMpn()` 的简单实现。

**归一化流程（三步）**：
1. **基础清理**：`strip()` → 大写 → 去多余空白 → 去中文括号
2. **后缀清理**：加载 `bom_mpn_suffix_rule`，按 `manufacturer_code` 匹配（null=通用），
   用 `suffixRegex` 从 MPN 尾部移除包装/封装/批号等后缀
3. **制造商别名归一**：加载 `bom_mfr_alias`，对制造商名做 `aliasName → canonicalName` 映射

```java
@Component
public class MpnNormEnhancer {

    // 注入 Mapper
    // @PostConstruct 加载规则缓存

    /** MPN 归一化 */
    public String normalizeMpn(String mpn);

    /** 制造商名称归一 */
    public String normalizeMfr(String mfrName);

    /** 完整归一化结果 */
    public NormResult normalize(String mpn, String mfrName);

    @Data
    public static class NormResult {
        private String normalizedMpn;
        private String normalizedMfr;
        private boolean suffixCleaned;    // 是否清理了后缀
        private boolean mfrAliasApplied;  // 是否应用了别名
        private String removedSuffix;     // 被清理的后缀
    }
}
```

**关键实现细节**：

- **规则缓存**：`@PostConstruct` 时加载 `bom_mpn_suffix_rule`（通常 < 200 条）和 `bom_mfr_alias`（通常 < 500 条），
  缓存为 `Map<String/*mfrCode*/, List<Pattern>>` 和 `Map<String/*upper alias*/, String/*canonical*/>`
- **后缀匹配顺序**：先匹配指定 `manufacturer_code` 的规则，再匹配通用规则（`manufacturer_code IS NULL`）
- **线程安全**：缓存只读，`@PostConstruct` 初始化后不变

- [ ] Step 1: 创建 `MpnNormEnhancer.java`
- [ ] Step 2: 实现 `normalizeMpn()`：基础清理 + 后缀规则匹配
- [ ] Step 3: 实现 `normalizeMfr()`：别名映射
- [ ] Step 4: 实现 `normalize()`：组合调用 + 返回 NormResult

---

### Task 4: Flyway V5 — bom_match_result 新增列

**Files:**
- Create: `db/migration/V5__enhancement_layer.sql`

**SQL 内容**：

```sql
-- P5 增强层：交叉校验 + MPN 归一化结果存储
ALTER TABLE bom_match_result
    ADD COLUMN mpn_norm           VARCHAR(255) DEFAULT NULL COMMENT 'MPN 归一化结果' AFTER wrapper,
    ADD COLUMN cross_check_status VARCHAR(12) DEFAULT NULL COMMENT 'PASS / WARN / FAIL / SKIPPED' AFTER mpn_norm,
    ADD COLUMN cross_check_detail JSON DEFAULT NULL COMMENT '交叉校验详情' AFTER cross_check_status;

-- 风险分级索引优化
CREATE INDEX idx_result_risk_cross ON bom_match_result (job_id, risk_level, cross_check_status);
```

- [ ] Step 1: 创建 `V5__enhancement_layer.sql`
- [ ] Step 2: 在 `BomMatchResultDO` 中新增 `mpnNorm`、`crossCheckStatus`、`crossCheckDetail` 字段

---

### Task 5: CrossValidator — 交叉校验

**Files:**
- Create: `enhance/CrossValidator.java`

**说明：**
对 L1~3 已命中的 GREEN 行执行参数反向验证。核心逻辑：

1. 查 GREEN 行（已有匹配物料编码）
2. 通过 `material_master_mirror` 获取物料的 `level4_code`
3. 加载对应的 `BomL4MatchProfileDO`
4. 用 `ParameterExtractor` 从客户描述中提取参数
5. 加载匹配物料在 `material_param_norm` 中的参数
6. 逐属性对比（硬约束 + 软约束）
7. 判定交叉校验结果：PASS / WARN / FAIL

**交叉校验结果判定规则**：

| 情况 | cross_check_status | risk 影响 |
|------|-------------------|-----------|
| 所有硬约束一致 & 所有软约束一致 | PASS | 不变（GREEN） |
| 硬约束一致 & 软约束有偏差 | WARN | GREEN → ORANGE + R_CROSS_WARN |
| 有硬约束不一致 | FAIL | GREEN → RED + R_CROSS_FAIL |
| 物料无 L4 配置 | SKIPPED | 不变 + R_CROSS_NO_PROFILE |
| 物料为非元器件 | SKIPPED | 不变 + R_CROSS_NOT_COMPONENT |
| 客户描述无法提取参数 | SKIPPED | 不变 |

```java
@Component
public class CrossValidator {

    // 注入 Mapper + ParameterExtractor + ParamScorer

    public CrossCheckSummary crossCheck(Long jobId);

    @Data
    public static class CrossCheckResult {
        private String extRowId;
        private String status;    // PASS / WARN / FAIL / SKIPPED
        private String level4Code;
        private List<ParamConflict> conflicts;
        private String skipReason;
    }

    @Data
    public static class ParamConflict {
        private String attrCode;
        private String customerValue;
        private String materialValue;
        private boolean isHard;
    }

    @Data
    public static class CrossCheckSummary {
        private int totalGreenRows;
        private int checkedRows;
        private int passRows;
        private int warnRows;
        private int failRows;
        private int skippedRows;
    }
}
```

**关键实现细节**：

- 复用 `ParameterExtractor.extractDeterministic()` 提取客户侧参数
- 复用 `ParamScorer.attrMatches()` 比对参数（需将其可见性从 package 提升或提取工具方法）
- `bom_param_extraction` 写入 `purpose = CROSS_CHECK` 的记录（与 L4 `MATCH` 区分）
- 对比时使用 `material_param_norm` 中匹配物料的参数（非候选查询，而是已确定的物料）
- 一次交叉校验只处理当前 job 的 GREEN 行（通常 500~2000 行）

- [ ] Step 1: 创建 `CrossValidator.java` 骨架 + 内部 DTO
- [ ] Step 2: 实现 `crossCheck()`：查 GREEN 行 → 获取物料 L4 → 提取参数 → 对比
- [ ] Step 3: 实现参数对比逻辑：数值属性容差 1e-6，文本属性 equalsIgnoreCase
- [ ] Step 4: 写入 `bom_param_extraction`（purpose=CROSS_CHECK）和更新 `bom_match_result`

---

### Task 6: RiskGrader — 统一风险分级

**Files:**
- Create: `enhance/RiskGrader.java`

**说明：**
收敛各步骤散落的 `riskLevel` 判定为统一引擎。最终分级规则：

**风险等级判定（从高到低扫描，取最严重）**：

| 条件 | risk_level |
|------|------------|
| 交叉校验 FAIL（硬属性冲突） | **RED** |
| 交叉校验 WARN（软属性偏差）+ 参数匹配 ORANGE | **RED** |
| L4 参数匹配：缺少硬约束 | **ORANGE** |
| L4 参数匹配：等价组接近 | **ORANGE** |
| L4 参数匹配：软约束不一致 | **ORANGE** |
| 交叉校验 WARN（软属性偏差，不叠加 ORANGE） | **ORANGE** |
| L0 历史描述匹配 | **YELLOW** |
| L4 参数匹配全一致 | **YELLOW** |
| L1~3 命中 + 交叉校验 PASS | **GREEN** |
| L0 历史精确匹配 | **GREEN** |
| 全级别未命中 | **GRAY** |

```java
@Component
public class RiskGrader {

    /**
     * 对 job 所有结果行执行统一风险分级。
     * 读取每行的 reason_codes + cross_check_status，计算最终 risk_level。
     */
    public GradingSummary gradeAll(Long jobId);

    /** 单行分级（纯函数，可单元测试） */
    public RiskLevel computeRisk(List<ReasonCode> reasons, String crossCheckStatus);

    @Data
    public static class GradingSummary {
        private int totalRows;
        private int greenRows;
        private int yellowRows;
        private int orangeRows;
        private int redRows;
        private int grayRows;
    }
}
```

**关键实现细节**：

- `computeRisk()` 是**纯函数**：输入 reason_codes 列表 + crossCheckStatus，输出 RiskLevel
- `gradeAll()` 遍历 job 所有 `bom_match_result` 行，调用 `computeRisk()`，更新 `risk_level`
- 兼容既有逻辑：已有的 reason_codes（如 `R_HIST`）映射到 `ReasonCode` 枚举后处理
- 更新 `bom_job.stats` 中的风险分布统计

- [ ] Step 1: 创建 `RiskGrader.java` 骨架 + GradingSummary
- [ ] Step 2: 实现 `computeRisk()`：纯函数，取 reason_codes 中最严重级别
- [ ] Step 3: 实现 `gradeAll()`：遍历结果行 → 解析 reason_codes → 计算 → 更新

---

### Task 7: CrossCheckStepHandler

**Files:**
- Create: `pipeline/steps/CrossCheckStepHandler.java`

**说明：**
`CROSS_CHECK` 步骤处理器。在 `HISTORY_DET` 之后执行。

```java
@Component("crossCheckStepHandler")
public class CrossCheckStepHandler implements StepHandler {

    @Override
    public StepResult execute(BomJobDO job) {
        // 1. 检查 enableCrossCheck
        // 2. 调用 CrossValidator.crossCheck(jobId)
        // 3. 更新 progress + stats
        // 4. → RISK_GRADING
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 清理 bom_param_extraction WHERE purpose='CROSS_CHECK'
        // 清理 bom_match_result 的 cross_check_* 字段
    }
}
```

**条件路由**：
- `enableCrossCheck = true`：执行校验 → `RISK_GRADING`
- `enableCrossCheck = false`：跳过 → `RISK_GRADING`（仍需走分级步骤）

- [ ] Step 1: 创建 `CrossCheckStepHandler.java`
- [ ] Step 2: 实现 execute：条件判断 + 调用 CrossValidator + 写进度
- [ ] Step 3: 实现 cleanupPrevious：幂等清理

---

### Task 8: RiskGradingStepHandler

**Files:**
- Create: `pipeline/steps/RiskGradingStepHandler.java`

**说明：**
`RISK_GRADING` 步骤处理器。在 `CROSS_CHECK` 之后执行。

```java
@Component("riskGradingStepHandler")
public class RiskGradingStepHandler implements StepHandler {

    @Override
    public StepResult execute(BomJobDO job) {
        // 1. 调用 RiskGrader.gradeAll(jobId)
        // 2. 更新 job.stats 风险分布
        // 3. → REVIEW_READY
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 风险分级是覆盖写，无需特殊清理
    }
}
```

- [ ] Step 1: 创建 `RiskGradingStepHandler.java`
- [ ] Step 2: 实现 execute + 统计更新

---

### Task 9: 状态机扩展 + 路由修改

**Files:**
- Modify: `pipeline/BomJobStateMachine.java`
- Modify: `pipeline/steps/HistoryDetStepHandler.java`

**状态机变更**：

```
// Before (P4):
HISTORY_DET  → {REVIEW_READY, FAILED}

// After (P5):
HISTORY_DET  → {CROSS_CHECK, FAILED}
CROSS_CHECK  → {RISK_GRADING, FAILED}
RISK_GRADING → {REVIEW_READY, FAILED}
```

**WORKER_STEP_HANDLERS 新增**：
```java
"CROSS_CHECK",   "crossCheckStepHandler",
"RISK_GRADING",  "riskGradingStepHandler"
```

**HistoryDetStepHandler 修改**：
```java
// Before: return StepResult.success("REVIEW_READY");
// After:  return StepResult.success("CROSS_CHECK");
```

**FAILED 重试目标新增**：
```java
Map.entry("FAILED", Set.of("PARSING", "MAPPING", "MATCHING_DET",
    "MATCHING_PARAM", "ADJUDICATING", "ASSEMBLING",
    "CROSS_CHECK", "RISK_GRADING", "REVIEW_PROCESSING"))
```

- [ ] Step 1: 修改 TRANSITIONS：HISTORY_DET→CROSS_CHECK、新增 CROSS_CHECK 和 RISK_GRADING 条目
- [ ] Step 2: 修改 WORKER_STEP_HANDLERS：新增 2 个条目（Map.of 升级为 Map.ofEntries，因超过 10 对）
- [ ] Step 3: 修改 HistoryDetStepHandler：返回 `CROSS_CHECK`
- [ ] Step 4: 修改 FAILED 的重试目标集合

---

### Task 10: AssemblingStepHandler + Level0HistoryMatcher 集成 MPN 归一化

**Files:**
- Modify: `pipeline/steps/AssemblingStepHandler.java`
- Modify: `enhance/Level0HistoryMatcher.java`

**AssemblingStepHandler 修改**：
```java
// convertRow() 中新增：
r.setMpnNorm(mpnNormEnhancer.normalizeMpn(row.getMpnA()));
```

**Level0HistoryMatcher 修改**：
```java
// 注入 MpnNormEnhancer
// normalizeMpn(mpn) → mpnNormEnhancer.normalizeMpn(mpn)
// findByMpnNorm() 使用归一化后的 MPN
```

- [ ] Step 1: `AssemblingStepHandler` 注入 `MpnNormEnhancer`，`convertRow()` 写入 `mpnNorm`
- [ ] Step 2: `Level0HistoryMatcher` 注入 `MpnNormEnhancer`，替换 `normalizeMpn()` 实现

---

### Task 11: 单元测试

**Files:**
- Create: `test/.../enhance/MpnNormEnhancerTest.java` — 10 cases
- Create: `test/.../enhance/CrossValidatorTest.java` — 8 cases
- Create: `test/.../enhance/RiskGraderTest.java` — 10 cases
- Create: `test/.../enums/ReasonCodeTest.java` — 3 cases

**MpnNormEnhancerTest（10 cases）**：
1. `basicClean_stripUppercase` — "  abc123  " → "ABC123"
2. `basicClean_removeSpaces` — "ABC 123 DEF" → "ABC123DEF"
3. `suffixClean_genericRule` — MPN 末尾 "-TR" 被通用规则移除
4. `suffixClean_mfrSpecific` — 指定制造商的后缀规则优先匹配
5. `suffixClean_noMatch` — 无匹配规则时保留原始 MPN
6. `mfrNorm_aliasApplied` — "SAMSUNG ELECTRO-MECHANICS" → "SAMSUNG"
7. `mfrNorm_noAlias` — 无别名时保留原名大写化
8. `mfrNorm_null` — null → null
9. `fullNormalize_combined` — MPN + 制造商同时归一化
10. `fullNormalize_emptyMpn` — 空 MPN → 空字符串

**CrossValidatorTest（8 cases）**：
1. `greenRow_allMatch_pass` — 硬+软全一致 → PASS
2. `greenRow_softMismatch_warn` — 软约束偏差 → WARN
3. `greenRow_hardMismatch_fail` — 硬约束冲突 → FAIL
4. `greenRow_noProfile_skip` — 无 L4 配置 → SKIPPED
5. `greenRow_notComponent_skip` — 非元器件 → SKIPPED
6. `greenRow_noParams_skip` — 无法提取参数 → SKIPPED
7. `crossCheck_onlyGreenRows` — 只校验 GREEN 行，YELLOW/ORANGE 不参与
8. `crossCheck_summary` — 统计正确

**RiskGraderTest（10 cases）**：
1. `computeRisk_green_crossPass` — GREEN + CROSS_PASS → GREEN
2. `computeRisk_yellow_histDesc` — R_HIST_DESC → YELLOW
3. `computeRisk_orange_paramPartial` — R_PARAM_PARTIAL → ORANGE
4. `computeRisk_orange_crossWarn` — R_CROSS_WARN → ORANGE
5. `computeRisk_red_crossFail` — R_CROSS_FAIL → RED
6. `computeRisk_red_crossWarn_plus_orange` — R_CROSS_WARN + R_PARAM_PARTIAL → RED
7. `computeRisk_gray_noMatch` — R_NO_MATCH → GRAY
8. `computeRisk_worst_wins` — 多个原因码取最严重
9. `gradeAll_updatesStats` — 分级后 stats 正确
10. `gradeAll_preservesExistingReasons` — 不覆盖已有的 reason_codes

**ReasonCodeTest（3 cases）**：
1. `allCodesHaveDescription` — 每个枚举值都有非空 description
2. `allCodesHaveDefaultRisk` — 每个枚举值都有非空 defaultRisk
3. `codeReturnsEnumName` — `code()` 返回枚举名

- [ ] Step 1: 创建 `MpnNormEnhancerTest.java`（10 cases）
- [ ] Step 2: 创建 `CrossValidatorTest.java`（8 cases，mock Mapper + ParameterExtractor）
- [ ] Step 3: 创建 `RiskGraderTest.java`（10 cases，`computeRisk` 纯函数可直接测试）
- [ ] Step 4: 创建 `ReasonCodeTest.java`（3 cases）

---

### Task 12: 集成测试

**Files:**
- Create: `test/.../enhance/P5EnhancementIntegrationTest.java` — 15 cases

**测试用例**：

1. `stateMachine_historyDetToCrossCheck` — HISTORY_DET → CROSS_CHECK 合法
2. `stateMachine_crossCheckToRiskGrading` — CROSS_CHECK → RISK_GRADING 合法
3. `stateMachine_riskGradingToReviewReady` — RISK_GRADING → REVIEW_READY 合法
4. `stateMachine_fullPath_p5` — 完整路径含 P5 两步骤合法
5. `mpnNorm_trSuffix_removed` — MPN "-TR" → 移除
6. `mpnNorm_case_insensitive` — 大小写归一
7. `crossCheck_pass_greenStaysGreen` — 交叉校验通过保持 GREEN
8. `crossCheck_fail_greenToRed` — 交叉校验失败提升 RED
9. `riskLevel_hierarchy` — RED > ORANGE > YELLOW > GREEN > GRAY
10. `riskLevel_worst_wins` — 多条原因取最严重
11. `reasonCode_coverage` — 所有枚举值在 P1~P5 中至少使用一次
12. `crossCheckStatus_values` — PASS/WARN/FAIL/SKIPPED 四种状态验证
13. `crossWarn_plus_paramOrange_isRed` — 交叉 WARN 叠加参数 ORANGE → RED
14. `gradeAll_statsUpdated` — 分级后 job.stats 更新正确
15. `mfrAlias_applied` — 制造商别名归一

---

### Task 13: 编译 + 全量测试 + 提交

- [ ] Step 1: `mvn compile -pl customer-bom-server` 编译通过
- [ ] Step 2: 运行 P5 新增测试（~46 cases）
- [ ] Step 3: 运行 P1~P4 回归测试（126 cases）
- [ ] Step 4: 全量通过后 `git commit`

---

## 四、依赖关系

```
Task 1 (实体/Mapper) ─┐
Task 2 (ReasonCode)  ─┤
Task 4 (Flyway V5)   ─┤
                      ├──→ Task 3 (MpnNormEnhancer)
                      │       ├──→ Task 10 (集成 MPN 归一化)
                      │       └──→ Task 11 (测试)
                      │
                      ├──→ Task 5 (CrossValidator) ─┐
                      │                              ├──→ Task 7 (CrossCheckStepHandler) ─┐
                      ├──→ Task 6 (RiskGrader)   ───┤                                     │
                      │                              └──→ Task 8 (RiskGradingStepHandler) ─┤
                      │                                                                     │
                      └──→ Task 9 (状态机/路由)  ──────────────────────────────────────────┤
                                                                                           │
                      Task 11 (单元测试) ◄─────────────────────────────────────────────────┤
                      Task 12 (集成测试) ◄─────────────────────────────────────────────────┤
                      Task 13 (编译/测试/提交) ◄───────────────────────────────────────────┘
```

**可并行组**：
- **Group A**（无依赖）：Task 1 + Task 2 + Task 4
- **Group B**（依赖 A）：Task 3 + Task 5 + Task 6（互不依赖）
- **Group C**（依赖 B）：Task 7 + Task 8 + Task 9 + Task 10
- **Group D**（依赖 C）：Task 11 + Task 12
- **Group E**（依赖 D）：Task 13

---

## 五、风险与应对

| 风险 | 影响 | 应对 |
|------|------|------|
| 交叉校验大量 GREEN 行为 RED/ORANGE | 审核负担激增 | `enableCrossCheck` 开关 + WARN 阈值配置化 |
| `material_param_norm` 数据不全 | 交叉校验大量 SKIPPED | 记录 skip 原因，P5 统计可观测性 |
| `bom_mpn_suffix_rule` 无种子数据 | MPN 归一化形同虚设 | 计划中附带 10 条常见规则的种子 SQL |
| Map.of 超过 10 个 entry 编译报错 | WORKER_STEP_HANDLERS 超限 | 改用 `Map.ofEntries()` |
| `ParamScorer.attrMatches()` 是 package-private | CrossValidator 无法直接调用 | 提取为 public static 工具方法或提升可见性 |
| `BomJobStateMachineTest` 路径再次需更新 | 回归失败 | Task 9 同步更新测试 |

---

## 六、文件清单

### 新增文件（14）

| # | 文件路径 | 说明 |
|---|----------|------|
| 1 | `domain/entity/BomMpnSuffixRuleDO.java` | MPN 后缀规则实体 |
| 2 | `domain/entity/BomMfrAliasDO.java` | 制造商别名实体 |
| 3 | `mapper/BomMpnSuffixRuleMapper.java` | Mapper |
| 4 | `mapper/BomMfrAliasMapper.java` | Mapper |
| 5 | `domain/enums/ReasonCode.java` | 原因码枚举 |
| 6 | `enhance/MpnNormEnhancer.java` | MPN 归一化增强器 |
| 7 | `enhance/CrossValidator.java` | 交叉校验器 |
| 8 | `enhance/RiskGrader.java` | 统一风险分级引擎 |
| 9 | `pipeline/steps/CrossCheckStepHandler.java` | CROSS_CHECK 步骤 |
| 10 | `pipeline/steps/RiskGradingStepHandler.java` | RISK_GRADING 步骤 |
| 11 | `db/migration/V5__enhancement_layer.sql` | Flyway 迁移 |
| 12 | `test/.../MpnNormEnhancerTest.java` | 10 cases |
| 13 | `test/.../CrossValidatorTest.java` | 8 cases |
| 14 | `test/.../RiskGraderTest.java` | 10 cases |
| 15 | `test/.../ReasonCodeTest.java` | 3 cases |
| 16 | `test/.../P5EnhancementIntegrationTest.java` | 15 cases |

### 修改文件（6）

| # | 文件路径 | 修改内容 |
|---|----------|----------|
| 1 | `domain/entity/BomMatchResultDO.java` | +3 字段 |
| 2 | `pipeline/BomJobStateMachine.java` | TRANSITIONS + WORKER_STEP_HANDLERS |
| 3 | `pipeline/steps/HistoryDetStepHandler.java` | 返回 CROSS_CHECK |
| 4 | `pipeline/steps/AssemblingStepHandler.java` | +MpnNormEnhancer, convertRow 写 mpnNorm |
| 5 | `enhance/Level0HistoryMatcher.java` | +MpnNormEnhancer 委托 |
| 6 | `test/.../BomJobStateMachineTest.java` | 路径+步骤断言更新 |

---

## 七、完成后管道状态

```
CREATED → PARSING → MAPPING → MAPPING_PENDING → MATCHING_DET
  → [MATCHING_PARAM] → ASSEMBLING → HISTORY_DET
  → CROSS_CHECK → RISK_GRADING → REVIEW_READY
  → REVIEW_PROCESSING → COMPLETED
```

**测试目标**：P5 新增 ~46 cases + P1~P4 回归 126 cases ≈ 172 cases 全绿。
