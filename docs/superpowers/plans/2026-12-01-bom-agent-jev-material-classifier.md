# Jev 物料分类集成 — 实施计划（v2: 两阶段分类架构）

- **日期**：2026-12-01
- **前置**：P4 Level 4 参数（✅）、starter `typesafe` 模块（✅ 已有 `SystemOneClient` / `JevCircuitBreaker`）
- **范围**：独立迭代，不绑定 P5/P6 版本号
- **状态**：📝 计划

---

## 一、背景与目标

### 1.1 现有方案的问题

P4 的物料分类分两步：
1. `L4CandidateResolver` 通过 `bom_l4_hint` 表（人工维护的 PREFIX/KEYWORD → L4 映射）生成候选
2. `LlmMaterialClassifier` 用 LLM 从候选中选择 L4

**问题**：

| 痛点 | 影响 |
|------|------|
| **没有 L1 层** | 26 个大类从未被显式判断，候选可能跨大类混杂 |
| **Hint 表是人工维护** | 新 L4 必须手动加 Hint，否则永远候选为空 |
| **LLM 延迟高** | 每批 20 行 ~3s，500 行 GRAY 需 ~75s |
| **候选无上下文约束** | Hint 命中多 L1 时候选列表可能跨大类（如电阻+电感混在一起） |

### 1.2 新方案：两阶段分类

```
物料行描述
    │
    ▼
┌─────────────────────────────────────────┐
│ 1️⃣ L1 分类器 (25 个可配大类)              │  ← 简单分类：Choice(25选1)
│   Input:  描述+封装+物料名                │     Jev ~100ms / LLM ~1s
│   Output: level1_code (如 "11")           │
│           + 是否为元器件（L1 在范围内=是） │
└─────────────────────────────────────────┘
    │ level1_code
    ▼
┌─────────────────────────────────────────┐
│ 2️⃣ L4 分类器 (L1 下的子集)               │  ← 精确分类
│   Input:  level1_code + 描述              │     Choice(3~50选1)
│   Output: level4_code + confidence        │     Jev ~100ms / LLM ~2s
└─────────────────────────────────────────┘
    │ level4_code
    ▼
  后续流程（参数抽取 / 候选查询 / 评分）
```

**关键优势**：
1. **L1 分类极简** — 25 个固定类，准确率 95%+
2. **L4 候选空间大幅缩小** — 从"靠 Hint 猜"→"L1 下全部 L4"，最大 50（集成电路）
3. **分类树表成为 single source of truth** — ETL 自动同步，新 L4 自动可用
4. **与 Jev 完美匹配** — 两次 Choice 调用 < 300ms 总计
5. **`bom_l4_hint` 表可废弃** — 分类树完全取代 Hint 的作用

### 1.3 L1 范围（可配置）

**默认范围**：`10~36`，排除 `30`（客供料）和 `34`（HET-软件）→ **25 个 L1**

| L1 | 名称 | L4 数 |
|----|------|-------|
| 10 | 自购原材料-电阻类 | 18 |
| 11 | 自购原材料-电容类 | 26 |
| 12 | 自购原材料-电感类 | 15 |
| 13 | 自购原材料-变压器 | 3 |
| 14 | 自购原材料-分立器件 | 20 |
| 15 | 自购原材料-集成电路 | **50** |
| 16 | 自购原材料-显示类 | 17 |
| 17 | 自购原材料-声响类 | 8 |
| 18 | 自购原材料-振荡器 | 3 |
| 19 | 自购原材料-保护器件 | 10 |
| 20 | 自购原材料-继电器 | 9 |
| 21 | 自购原材料-开关类 | 19 |
| 22 | 自购原材料-电池类 | 7 |
| 23 | 自购原材料-接插件 | 20 |
| 24 | 自购原材料-线材类 | 5 |
| 25 | 自购原材料-印制电路板 | 6 |
| 26 | 自购原材料-五金 | 28 |
| 27 | 自购原材料-塑胶类 | 32 |
| 28 | 自购原材料-包材类 | 43 |
| 29 | 自购原材料-辅材类 | 21 |
| 31 | 自购原材料-马达类 | 4 |
| 32 | 自购原材料-传感器 | 26 |
| 33 | 自购原材料-模组 | 22 |
| 35 | 自购原材料-天线 | 8 |
| 36 | 部件（PCBA） | 37 |

**总计**：25 个 L1，~460 个 L4

### 1.4 范围

| 包含 | 不包含 |
|------|--------|
| 分类树本地表 `bom_material_category` + ETL SQL | ETL 工具本身（用户配置） |
| `MaterialCategoryService`（查分类树） | Jev 管理 UI |
| `Level1Classifier` 接口 + Jev/LLM 两种实现 | Jev API Key 自动轮换 |
| `JevMaterialClassifier`（两阶段 Jev 分类） | Jev 自定义模型训练 |
| `JevCircuitBreaker` 集成 | LLM 参数抽取的 Jev 替代 |
| `L4CandidateResolver` 重构（Hint → 分类树） | |
| `BomProperties.jev` 配置子节点 | |
| `bom_l4_hint` 表废弃路径 | |
| 单元测试 + 集成测试 | |

---

## 二、数据基础 — 分类树表 + ETL

### 2.1 BOM MySQL 本地表结构

```sql
-- Flyway V6: 分类树本地镜像（ETL 定时从 PG material_classification 同步）
CREATE TABLE bom_material_category (
  level4_code       VARCHAR(16) PRIMARY KEY COMMENT 'L4 编码（唯一键）',
  level1_code       VARCHAR(4)  NOT NULL COMMENT 'L1 大类编码',
  level1_name       VARCHAR(64) NOT NULL COMMENT 'L1 大类名称',
  level2_code       VARCHAR(8)  NOT NULL COMMENT 'L2 编码',
  level2_name       VARCHAR(64) NOT NULL COMMENT 'L2 名称',
  level3_code       VARCHAR(12) NOT NULL COMMENT 'L3 编码',
  level3_name       VARCHAR(64) NOT NULL COMMENT 'L3 名称',
  level4_name       VARCHAR(128) NOT NULL COMMENT 'L4 名称',
  level4_name_en    VARCHAR(128) DEFAULT NULL COMMENT 'L4 英文名',
  component_short_name VARCHAR(32) DEFAULT NULL COMMENT '简称（如 RES, CAP）',
  functionality     TEXT DEFAULT NULL COMMENT '功能描述',
  purpose           TEXT DEFAULT NULL COMMENT '用途',
  working_principle TEXT DEFAULT NULL COMMENT '工作原理',
  standard_type     VARCHAR(16) DEFAULT NULL COMMENT '标准件/非标准件',
  preferred         VARCHAR(4)  DEFAULT NULL COMMENT '是否涉及优选',
  synced_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '同步时间',
  INDEX idx_category_l1 (level1_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料四级分类树（ETL 同步自 PG material_classification）';
```

### 2.2 ETL 源端 SQL（PostgreSQL）

```sql
-- 全量刷新 SQL（建议每日凌晨执行一次）
SELECT
  level4_code,
  level1_code,
  level1_name,
  level2_code,
  level2_name,
  level3_code,
  level3_name,
  level4_name,
  level4_name_en,
  component_short_name,
  functionality,
  purpose,
  working_principle,
  standard_type,
  preferred,
  NOW() AS synced_at
FROM material_classification
WHERE del_flag = 0
ORDER BY level4_code;
```

**说明**：
- 源表 `material_classification` 在 PostgreSQL（auto-ontology MCP 连接的库）
- ETL 工具由用户配置，做 UPSERT（`ON DUPLICATE KEY UPDATE`）同步到 BOM MySQL
- 分类树稳定性高，每日一次足够；新增 L4 次日自动可用

---

## 三、现有代码分析

### 3.1 starter 中可用的 Jev 组件

| 组件 | 路径 | 用途 |
|------|------|------|
| `SystemOneClient` | `capability/typesafe/SystemOneClient.java` | 传输层 SPI：`ask(state, questions, timeout)` → `Mono<SystemOneResult>` |
| `SystemOneQuestion.Choice` | `capability/typesafe/SystemOneQuestion.java` | 单选问题：`instructions` + `criteria(code→desc)` |
| `SystemOneAnswer.Choice` | `capability/typesafe/SystemOneAnswer.java` | 单选答案：`choice` + `confidence` |
| `SystemOneResult` | `capability/typesafe/SystemOneResult.java` | 批量结果：`model` + `answers` + `latencyMs` |
| `JevCircuitBreaker` | `capability/typesafe/JevCircuitBreaker.java` | 熔断器：`allowRequest()` / `onSuccess()` / `onFailure()` |
| `TypeSafeConfiguration` | `capability/typesafe/TypeSafeConfiguration.java` | 自动装配：`@ConditionalOnProperty("customer-work.typesafe.enabled")` |

### 3.2 BOM 现有分类体系（待改造）

| 组件 | 现状 | 改造方向 |
|------|------|----------|
| `MaterialClassifier` 接口 | 只有 `classifyBatch()` | 新增 `Level1Classifier` 独立接口 |
| `LlmMaterialClassifier` | 唯一实现，分类+参数一体 | 拆出 L1 分类逻辑，保留作为降级 |
| `L4CandidateResolver` | Hint 表驱动 | 改为查 `bom_material_category` 分类树 |
| `bom_l4_hint` 表 | 人工维护 | 废弃（分类树取代） |
| `BomProperties` | 无 Jev 配置 | 新增 `jev` 子节点 |

---

## 四、详细任务

---

### Task 1: Flyway V6 — 分类树本地表

**Files:**
- Create: `resources/db/migration/V6__material_category_tree.sql`

**内容**：
- CREATE TABLE `bom_material_category`（结构见 §2.1）
- 表创建即可，数据由 ETL 填充

- [ ] Step 1: 创建 Flyway 迁移脚本 `V6__material_category_tree.sql`

---

### Task 2: 分类树实体 + Mapper + Service

**Files:**
- Create: `domain/entity/BomMaterialCategoryDO.java`
- Create: `mapper/BomMaterialCategoryMapper.java`
- Create: `enhance/MaterialCategoryService.java`

**MaterialCategoryService 接口**：

```java
@Service
@RequiredArgsConstructor
public class MaterialCategoryService {

    private final BomMaterialCategoryMapper categoryMapper;
    private final BomProperties bomProperties;

    /** 获取有效 L1 列表（code → name），按配置范围过滤 */
    public Map<String, String> getLevel1Options() { ... }

    /** 获取指定 L1 下的所有 L4（code → name） */
    public Map<String, String> getLevel4ByLevel1(String level1Code) { ... }

    /** 判断 level1Code 是否在 BOM 处理范围内 */
    public boolean isInScope(String level1Code) { ... }

    /** 获取 L4 详情（含 functionality/purpose，可用于丰富 Jev state） */
    public BomMaterialCategoryDO getLevel4Detail(String level4Code) { ... }
}
```

- 内部使用 `@Cacheable`（Caffeine / Spring Cache），TTL 1 小时
- L1 范围从 `BomProperties.jev.l1Scope` 读取

- [ ] Step 1: 创建 `BomMaterialCategoryDO.java` + `BomMaterialCategoryMapper.java`
- [ ] Step 2: 创建 `MaterialCategoryService.java`，实现 4 个方法 + 缓存

---

### Task 3: BomProperties 新增 Jev 配置

**Files:**
- Modify: `config/BomProperties.java`

**新增配置**：

```java
/** Jev 物料分类配置 */
private final JevClassification jev = new JevClassification();

@Data
public static class JevClassification {
    /** 是否启用 Jev 分类（需 customer-work.typesafe.enabled=true 才生效） */
    private boolean enabled = true;
    /** 分类调用超时（毫秒） */
    private long timeoutMs = 2000;
    /** 熔断器：连续失败阈值 */
    private int circuitBreakerFailureThreshold = 3;
    /** 熔断器：打开后等待试探时间（毫秒） */
    private long circuitBreakerOpenDurationMs = 30000;
    /** 最低置信度阈值，低于此值视为分类失败 */
    private double minConfidence = 0.5;
    /** 单次 Jev 调用最大问题数（官方建议 ≤ 20） */
    private int batchSize = 20;
    /** L1 范围：默认 10~36，排除 30/34 */
    private Set<String> l1Scope = new LinkedHashSet<>(List.of(
        "10","11","12","13","14","15","16","17","18","19",
        "20","21","22","23","24","25","26","27","28","29",
        "31","32","33","35","36"));
    /** L1 排除列表（优先级高于 l1Scope） */
    private Set<String> l1Exclude = new LinkedHashSet<>(List.of("30", "34"));
}
```

- [ ] Step 1: 在 `BomProperties.java` 新增 `JevClassification` 内部类

---

### Task 4: Level1Classifier 接口 + 两种实现

**Files:**
- Create: `enhance/classify/Level1Classifier.java`（接口）
- Create: `enhance/classify/JevLevel1Classifier.java`（Jev 实现）
- Create: `enhance/classify/LlmLevel1Classifier.java`（LLM 降级实现）
- Create: `enhance/classify/Level1Result.java`（结果 DTO）

**Level1Classifier 接口**：

```java
public interface Level1Classifier {

    /**
     * 批量判断 L1 分类。
     * @param requests 每行包含 description, wrapper, custMaterialName
     * @return 每行的 L1 分类结果
     */
    List<Level1Result> classifyLevel1Batch(List<ClassificationRequest> requests);
}
```

**Level1Result DTO**：

```java
@Data @Builder
public class Level1Result {
    private String extRowId;
    private String level1Code;    // null = 未命中任何 L1
    private String level1Name;
    private double confidence;
    private boolean inScope;      // 是否在 BOM 处理范围内
    private String source;        // "JEV" / "LLM"
}
```

**JevLevel1Classifier — Jev Choice 实现**：

```
state = "描述: {description} | 封装: {wrapper} | 物料名: {custMaterialName}"

Question: Choice {
  instructions: "判断该物料属于以下哪个一级分类大类。如无法判断，选 unknown。"
  criteria: {
    "10": "电阻类 - 固定电阻、可变电阻、热敏电阻等",
    "11": "电容类 - 陶瓷电容、电解电容、薄膜电容等",
    "12": "电感类 - 功率电感、信号电感、滤波器等",
    ...（25 个 L1 + 1 个 "unknown"）
  }
}
```

- Jev 熔断时降级到 `LlmLevel1Classifier`
- LLM 实现：prompt 包含 25 个 L1 选项，让 LLM 返回 JSON `{"level1_code":"11"}`
- **L1 分类不依赖 L4 分类**，是完全独立的功能

- [ ] Step 1: 创建 `Level1Classifier.java` 接口 + `Level1Result.java` DTO
- [ ] Step 2: 创建 `JevLevel1Classifier.java`（Jev Choice 25选1 + 熔断降级）
- [ ] Step 3: 创建 `LlmLevel1Classifier.java`（LLM prompt 降级方案）

---

### Task 5: L4CandidateResolver 重构 — 从 Hint 到分类树

**Files:**
- Modify: `enhance/param/L4CandidateResolver.java`
- Modify: `enhance/Level4ParamMatcher.java`

**重构方向**：

```java
// 旧：Hint 表驱动
Map<String, String> l4Candidates = l4CandidateResolver.resolve(
    prefix, result.getDescription(), null, result.getWrapper());

// 新：分类树驱动
Map<String, String> l4Candidates = materialCategoryService.getLevel4ByLevel1(level1Code);
```

**L4CandidateResolver 新逻辑**：
1. ~~从 bom_l4_hint 查 PREFIX/KEYWORD~~（废弃）
2. 直接从 `MaterialCategoryService.getLevel4ByLevel1(level1Code)` 获取该 L1 下所有 L4
3. 如果 L1 有 L2 信息可用（如位号前缀 R → L2=1001 固定电阻器 / L2=1002 可变电阻器），
   可进一步缩小到 L2 下的 L4（可选优化，非必须）

**Level4ParamMatcher 改造**：
1. 在分类前先调 `level1Classifier.classifyLevel1Batch()`
2. 用 L1 结果过滤非元器件行
3. 用 L1 编码查分类树获取 L4 候选
4. 再走现有的 `materialClassifier.classifyBatch()`（此时 l4Candidates 来自分类树）

- [ ] Step 1: `L4CandidateResolver.resolve()` 新增 `resolveByLevel1(String level1Code)` 方法
- [ ] Step 2: `Level4ParamMatcher.matchFromParams()` 中插入 L1 分类步骤
- [ ] Step 3: 保留旧 Hint 逻辑作为 fallback（分类树为空时退回 Hint），后续版本再废弃

---

### Task 6: JevMaterialClassifier — 两阶段 Jev 分类

**Files:**
- Create: `enhance/param/JevMaterialClassifier.java`
- Create: `config/BomJevConfiguration.java`

**核心流程**：

```java
@Override
public List<ClassificationResult> classifyBatch(List<ClassificationRequest> requests) {
    if (!bomProperties.getJev().isEnabled() || !circuitBreaker.allowRequest()) {
        return llmFallback.classifyBatch(requests);
    }

    try {
        // requests 中已经带了 l4Candidates（由 Level4ParamMatcher 通过分类树填充）
        // JevMaterialClassifier 只做 L4 阶段的 Jev Choice
        List<ClassificationResult> results = classifyL4WithJev(requests);
        circuitBreaker.onSuccess();
        return results;
    } catch (Exception e) {
        circuitBreaker.onFailure();
        return llmFallback.classifyBatch(requests);
    }
}
```

**L4 Jev Choice 问题构建**：

```
state = "描述: 100nF ±10% 50V X7R 0603 | 封装: 0603 | 物料名: GRM188R71H104KA93D"

Question: Choice {
  instructions: "该物料属于「电容类」大类。判断它属于以下哪个四级细分类。如无法判断，选 none。"
  criteria: {
    "11010101": "X1安规薄膜电容器",
    "11010102": "X2安规薄膜电容器",
    "11060201": "贴片陶瓷电容器",
    ...（该 L1 下所有 L4 + "none"）
  }
}
```

**条件装配**：

```java
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "bom.jev", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(SystemOneClient.class)
public class BomJevConfiguration {

    @Bean @Primary
    public MaterialClassifier jevMaterialClassifier(...) { ... }

    @Bean @Primary
    public Level1Classifier jevLevel1Classifier(...) { ... }
}
```

**装配矩阵**：

| `typesafe.enabled` | `bom.jev.enabled` | Level1Classifier | MaterialClassifier |
|---------------------|--------------------|------------------|--------------------|
| `true` | `true`（默认） | **JevLevel1Classifier** | **JevMaterialClassifier** |
| `true` | `false` | LlmLevel1Classifier | LlmMaterialClassifier |
| `false` | 任意 | LlmLevel1Classifier | LlmMaterialClassifier |

- [ ] Step 1: 创建 `JevMaterialClassifier.java`（L4 阶段 Jev Choice + 熔断降级）
- [ ] Step 2: 创建 `BomJevConfiguration.java`（@Primary 条件装配）

---

### Task 7: LlmNode 枚举 + 调用记录

**Files:**
- Modify: `domain/enums/LlmNode.java`

**新增**：
- `JEV_L1_CLASSIFY` — Jev L1 分类调用
- `JEV_L4_CLASSIFY` — Jev L4 分类调用

Jev 调用记录写入现有 `bom_llm_call` 表，`model` 取 `SystemOneResult.model()`。

- [ ] Step 1: `LlmNode` 新增两个枚举值
- [ ] Step 2: 在 `JevLevel1Classifier` 和 `JevMaterialClassifier` 中写调用记录

---

### Task 8: 单元测试

**Files:**
- Create: `test/.../enhance/classify/JevLevel1ClassifierTest.java` — 8 cases
- Create: `test/.../enhance/param/JevMaterialClassifierTest.java` — 10 cases
- Create: `test/.../enhance/MaterialCategoryServiceTest.java` — 6 cases

**L1 分类器测试**（8 cases）：

1. `jevSuccess_returnsCorrectL1` — Jev 正常返回 L1 编码
2. `jevLowConfidence_treatedAsUnknown` — 低置信度视为未知
3. `jevUnknown_inScopeFalse` — 返回 "unknown" 时 inScope=false
4. `circuitBreakerOpen_fallbackToLlm` — 熔断打开降级 LLM
5. `jevFails_fallbackToLlm` — Jev 异常降级 LLM
6. `batchSplit_multipleCalls` — 超 batchSize 拆分
7. `l1NotInScope_inScopeFalse` — L1 编码不在配置范围
8. `emptyRequests_emptyResults` — 空请求

**L4 分类器测试**（10 cases）：

1. `jevSuccess_returnsJevResult` — 正常返回 L4
2. `jevLowConfidence_treatedAsNone` — 低置信度视为未分类
3. `jevDisabled_fallbackToLlm` — 未启用时走 LLM
4. `circuitBreakerOpen_fallbackToLlm` — 熔断降级
5. `jevFails_fallbackToLlm` — 异常降级
6. `jevFails_circuitBreakerTrips` — 连续失败触发熔断
7. `circuitBreakerHalfOpen_success_closes` — 半开恢复
8. `noneChoice_isComponentFalse` — 返回 "none"
9. `batchSplit_multipleCalls` — 批拆分
10. `emptyRequests_emptyResults` — 空请求

**分类树服务测试**（6 cases）：

1. `getLevel1Options_filtered` — L1 范围过滤正确
2. `getLevel4ByLevel1_returnsAll` — 返回指定 L1 下所有 L4
3. `isInScope_correctFiltering` — 范围判断
4. `emptyCategory_returnsEmpty` — 空表返回空
5. `excludeList_appliedCorrectly` — 排除列表生效
6. `cacheHit_noSecondQuery` — 缓存命中

- [ ] Step 1: 创建 L1 分类器测试
- [ ] Step 2: 创建 L4 分类器测试
- [ ] Step 3: 创建分类树服务测试

---

### Task 9: 集成测试

**Files:**
- Create: `test/.../enhance/classify/TwoStageClassificationIntegrationTest.java` — 8 cases

1. `l1ThenL4_fullPipeline` — 完整两阶段分类流程
2. `l1OutOfScope_skipL4` — L1 不在范围时跳过 L4 分类
3. `l1Jev_l4Jev_bothSuccess` — 两阶段都走 Jev
4. `l1Jev_l4Fallback_mixedSource` — L1 Jev 成功，L4 降级 LLM
5. `categoryTreeEmpty_fallbackToHint` — 分类树为空时回退到 Hint
6. `l4InCandidates_validation` — L4 结果必须在候选中
7. `configMatrix_jevDisabled_bothUseLlm` — 配置矩阵验证
8. `classificationSource_correctlyMarked` — source 标记正确（JEV/LLM）

- [ ] Step 1: 创建两阶段集成测试

---

### Task 10: 编译 + 全量测试 + 提交

- [ ] Step 1: `mvn compile` 编译通过
- [ ] Step 2: 运行新增测试（~32 cases）
- [ ] Step 3: 运行 P1~P5 回归测试（180 cases）
- [ ] Step 4: 全量通过后 `git commit`

---

## 五、依赖关系

```
Task 1 (Flyway V6) ──→ Task 2 (实体+Mapper+Service)
                                    │
Task 3 (BomProperties Jev 配置) ────┤
                                    │
                   Task 4 (Level1Classifier 接口+实现)
                                    │
                   Task 5 (L4CandidateResolver 重构) ◄── Task 2
                                    │
                   Task 6 (JevMaterialClassifier + 装配)
                                    │
                   Task 7 (LlmNode 枚举)
                                    │
              ┌─────────────────────┤
              │                     │
        Task 8 (单元测试)      Task 9 (集成测试)
              │                     │
              └─────────┬───────────┘
                        │
                  Task 10 (编译/测试/提交)
```

---

## 六、Jev 问题构建示例

### 阶段一：L1 分类

**Input**：描述 "100nF ±10% 50V X7R 0603"

```json
{
  "state": "描述: 100nF ±10% 50V X7R 0603 | 封装: 0603 | 物料名: GRM188R71H104KA93D",
  "questions": {
    "l1_ROW001": {
      "type": "choice",
      "instructions": "判断该物料属于以下哪个一级分类大类。如无法判断，选 unknown。",
      "criteria": {
        "10": "电阻类 — 固定电阻、可变电阻、热敏/压敏电阻等",
        "11": "电容类 — 陶瓷电容、电解电容、薄膜电容、钽电容等",
        "12": "电感类 — 功率电感、信号电感、滤波器、互感器等",
        "13": "变压器 — 低频/高频/网络变压器",
        "14": "分立器件 — 二极管、三极管、MOS管、IGBT等",
        "15": "集成电路 — MCU、存储器、电源IC、驱动IC等",
        "unknown": "无法判断或不属于以上任何分类"
      }
    }
  }
}
```

**Jev 返回**：
```json
{
  "model": "jev-1.13.0",
  "answers": {
    "l1_ROW001": { "type": "choice", "choice": "11", "confidence": 0.98 }
  },
  "latencyMs": 95
}
```

### 阶段二：L4 分类（L1=11 → 电容类 26 个 L4）

```json
{
  "state": "描述: 100nF ±10% 50V X7R 0603 | 封装: 0603 | 物料名: GRM188R71H104KA93D\n分类: 电容类",
  "questions": {
    "l4_ROW001": {
      "type": "choice",
      "instructions": "该物料属于「电容类」。判断它属于以下哪个四级细分。如无法判断，选 none。",
      "criteria": {
        "11010101": "X1安规薄膜电容器",
        "11010102": "X2安规薄膜电容器",
        "11010201": "薄膜电容器",
        "11020101": "法拉电容器",
        "11040101": "低压固态电容器",
        "11040201": "低压铝电解电容器",
        "11050101": "钽电容器",
        "11060101": "径向独石电容器",
        "11060201": "贴片陶瓷电容器",
        "11060301": "Y1安规圆片电容器",
        "11070101": "云母电容器",
        "none": "无法判断"
      }
    }
  }
}
```

**Jev 返回**：
```json
{
  "model": "jev-1.13.0",
  "answers": {
    "l4_ROW001": { "type": "choice", "choice": "11060201", "confidence": 0.97 }
  },
  "latencyMs": 112
}
```

### 映射到 ClassificationResult

```java
ClassificationResult.builder()
    .extRowId("ROW001")
    .level4Code("11060201")
    .l4Confidence(0.97)
    .isComponent(true)
    .classificationSource("JEV")
    .normAttrs(Map.of())     // Jev 不抽取参数，由 ParameterExtractor 后续处理
    .missingHard(List.of())
    .build();
```

---

## 七、风险与应对

| 风险 | 影响 | 应对 |
|------|------|------|
| **分类树表为空**（ETL 未执行） | L4 候选列表为空 | 回退到 Hint 表（Task 5 保留 fallback） |
| **Jev L1 分类精度不足** | L1 分错导致 L4 候选全错 | L1 低置信度阈值 0.5，低于则不采信 |
| **L4 候选过多**（集成电路 50 个） | Jev Choice 50 个选项效果未知 | 实测评估，必要时引入 L2 中间步骤 |
| **Jev 两次调用延迟叠加** | L1 ~100ms + L4 ~100ms = ~200ms/行 | 仍远优于 LLM ~3s/批 |
| **bom_l4_hint 废弃影响** | 依赖 Hint 的旧逻辑失效 | 渐进废弃：先 fallback，后版本再删 |
| **`Mono.block()` 在 reactive 线程池** | 阻塞 reactor 线程 | BOM worker 是独立线程池，非 reactor |
| **ETL 同步延迟** | 新增 L4 次日才可用 | 可接受，分类树变更频率低（季度级） |

---

## 八、文件清单

### 新增文件（9）

| # | 文件路径 | 说明 |
|---|----------|------|
| 1 | `resources/db/migration/V6__material_category_tree.sql` | 分类树本地表 |
| 2 | `domain/entity/BomMaterialCategoryDO.java` | 分类树实体 |
| 3 | `mapper/BomMaterialCategoryMapper.java` | 分类树 Mapper |
| 4 | `enhance/MaterialCategoryService.java` | 分类树查询服务（含缓存） |
| 5 | `enhance/classify/Level1Classifier.java` | L1 分类接口 |
| 6 | `enhance/classify/JevLevel1Classifier.java` | L1 Jev 实现 |
| 7 | `enhance/classify/LlmLevel1Classifier.java` | L1 LLM 降级实现 |
| 8 | `enhance/classify/Level1Result.java` | L1 结果 DTO |
| 9 | `enhance/param/JevMaterialClassifier.java` | L4 Jev 分类器（两阶段） |

### 修改文件（4）

| # | 文件路径 | 修改内容 |
|---|----------|----------|
| 1 | `config/BomProperties.java` | +JevClassification 内部类（含 l1Scope） |
| 2 | `enhance/param/L4CandidateResolver.java` | +resolveByLevel1() 方法，Hint 降级 |
| 3 | `enhance/Level4ParamMatcher.java` | 插入 L1 分类步骤 |
| 4 | `domain/enums/LlmNode.java` | +JEV_L1_CLASSIFY, +JEV_L4_CLASSIFY |

### 新增测试文件（3）

| # | 文件路径 | Cases |
|---|----------|-------|
| 1 | `test/.../classify/JevLevel1ClassifierTest.java` | 8 |
| 2 | `test/.../param/JevMaterialClassifierTest.java` | 10 |
| 3 | `test/.../classify/TwoStageClassificationIntegrationTest.java` | 14 |

### 废弃路径

| 组件 | 当前版本 | 下一版本 |
|------|----------|----------|
| `bom_l4_hint` 表 | 保留作为 fallback | 删除 |
| `L4CandidateResolver.resolveByPrefix/Keyword` | 保留作为 fallback | 删除 |
| `BomL4HintMapper` | 保留 | 删除 |

---

## 九、性能预期

| 场景 | 延迟（500 行 GRAY） | LLM 调用 |
|------|---------------------|----------|
| **现有 LLM-only** | ~75s（25 批 × 3s） | 25 次 |
| **两阶段 Jev 正常** | **~10s**（L1: 25批×100ms + L4: 25批×100ms） | 0 次 |
| **L1 Jev + L4 降级 LLM** | ~40s（L1: 2.5s + L4: 25批×1.5s less tokens） | 25 次（但候选更精准） |
| **全部降级 LLM** | ~75s + 首批超时惩罚 | 25 次（同现有） |
| **全部熔断后** | ~75s（同现有，无超时惩罚） | 25 次 |

**两阶段 Jev 正常路径预计 7.5 倍加速**（75s → 10s），且零 LLM token 消耗。
