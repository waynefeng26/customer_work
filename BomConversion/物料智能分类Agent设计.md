# 物料智能分类 Agent 设计

文档编号：HET-MAT-INTEL-20261127-001  
版　　本：V1.0  
编 写 人：AI Agent  
编写日期：2026-11-27  
上游文档：《BOM 转换 Agent 详细设计》V3.0、《平台评估报告》  
文档定位：将 BOM 转换 Agent 中的 L4 参数匹配（物料分类 + 参数抽取 + 候选裁决）提取为独立的、可复用的物料智能分类 Agent，并引入 Jev（TypeSafe System One）决策服务替代大部分 LLM 调用

---

## 一、背景与动机

### 1.1 为什么要独立

BOM 转换 Agent 中的 L4 判定（给定物料名称+描述/规格参数 → 分类+抽参+匹配）不仅服务于 BOM 转换，还被以下业务场景需要：

| 业务场景 | 输入 | 需要的 L4 能力 | 输出 |
|---------|------|--------------|------|
| **BOM 转换** | 客户 BOM 行（名称+描述+封装） | L4 分类 → 参数抽取 → 候选匹配 → 裁决 | 匹配到的公司物料编码 |
| **物料目录搜索** | 用户输入的规格描述 | L4 分类 → 参数抽取 → 候选查询 | 符合规格的物料列表 |
| **来料检验** | 物料标签上的规格文本 | L4 分类 → 参数抽取 → 与采购单对比 | 规格一致/偏差报告 |
| **替代料推荐** | 一个已知物料的规格 | 参数抽取 → 相似候选查询 → 排序 | 可替代物料列表 |
| **工程变更评估** | 旧规格 → 新规格 | 两份参数抽取 → 差异对比 | 变更影响范围 |
| **智能报价** | 客户询价中的物料描述 | L4 分类 → 参数抽取 → 价格库匹配 | 价格信息 |
| **供应商物料对标** | 供应商规格书描述 | L4 分类 → 参数抽取 → 与公司物料对比 | 对标结果 |

**如果把 L4 判定留在 BOM 转换内部**，每个新场景都要重新实现一套"分类→抽参→匹配"逻辑，或者不得不依赖 BOM 转换 Agent 的内部接口（耦合）。

### 1.2 Jev 适用性发现

对照 L4 判定的五个子步骤与 Jev 的三种原语：

| L4 子步骤 | 判定本质 | Jev 原语 | 匹配度 |
|----------|---------|---------|--------|
| **物料分类**（从 ≤10 个 L4 候选中选一个） | 多选一 | **Choice**（≤255 选项） | ★★★★★ 完美匹配 |
| **非元器件检测**（`not_a_component`） | 是/否 | **Noul**（是/否概率） | ★★★★★ 完美匹配 |
| **分类置信度**（`l4_confidence`） | 确定性打分 | **Score**（2~10 档） | ★★★★☆ 高度匹配 |
| **候选裁决**（从 ≤5 个等价组中选一个） | 多选一 | **Choice** | ★★★★★ 完美匹配 |
| **参数抽取**（从描述中提取结构化参数） | 信息提取 | — | ☆☆☆☆☆ 不适用 |

**4/5 的 L4 子步骤恰好对应 Jev 原语**，这不是巧合——L4 判定的核心动作是**分类与决策**（从有限候选中选择），而非**生成**（产出新文本），前者正是 Jev 的设计目标。

参数抽取（唯一不适合 Jev 的步骤）中的大部分工作可由**确定性正则规则**完成（见 BOM 详细设计 7.8 节），只有复杂/歧义描述才需要 LLM 兜底。

---

## 二、总体架构

### 2.1 Agent 定位

```
                    ┌─────────────────────────────────┐
                    │  物料智能分类 Agent                │
                    │  (Material Intelligence Agent)   │
                    │                                  │
                    │  ┌───────────────────────────┐   │
                    │  │  Jev 决策层（快路径）       │   │
                    │  │  · L4 分类 (Choice)        │   │
                    │  │  · 非元器件检测 (Noul)      │   │
                    │  │  · 分类置信度 (Score)       │   │
                    │  │  · 候选裁决 (Choice)        │   │
                    │  │  延迟 ~100ms，自带熔断     │   │
                    │  └────────────┬──────────────┘   │
                    │               │ 降级时走下层       │
                    │  ┌────────────▼──────────────┐   │
                    │  │  LLM 层（慢路径/兜底）      │   │
                    │  │  · 复杂参数抽取             │   │
                    │  │  · Jev 熔断时的分类降级      │   │
                    │  │  延迟 ~1s                  │   │
                    │  └────────────┬──────────────┘   │
                    │               │                  │
                    │  ┌────────────▼──────────────┐   │
                    │  │  确定性规则层               │   │
                    │  │  · 正则参数解析             │   │
                    │  │  · 单位换算/别名            │   │
                    │  │  · 参数匹配 SQL             │   │
                    │  │  · 评分/排序                │   │
                    │  └───────────────────────────┘   │
                    └─────────────────────────────────┘
                           ▲              ▲
                           │              │
              ┌────────────┘              └────────────┐
              │                                        │
    ┌─────────┴──────────┐              ┌──────────────┴──────┐
    │ BOM 转换 Agent      │              │ 物料目录搜索 / 报价  │
    │ (主要消费方)         │              │ / 来料检验 / ...     │
    └────────────────────┘              └─────────────────────┘
```

### 2.2 在 customer_work 中的模块位置

```
customer-work-starter/
  └─ capability/
     ├─ typesafe/           ← Jev 基础设施（已有）
     │  ├─ SystemOneClient
     │  ├─ SystemOneQuestion
     │  ├─ JevDecisionService   ← 客服决策点（已有）
     │  └─ ...
     └─ materialintel/      ← 物料智能分类（新增，同级别）
        ├─ MaterialClassifier.java         # 核心分类入口
        ├─ MaterialDecisionService.java    # Jev 决策点定义（L4 场景专用）
        ├─ ParameterExtractor.java         # 参数抽取（确定性 + LLM 兜底）
        ├─ CandidateQueryService.java      # 候选查询 SQL
        ├─ CandidateAdjudicator.java       # 候选裁决
        ├─ MaterialIntelProperties.java    # 配置
        └─ MaterialIntelConfiguration.java # 自动装配
```

**为什么放在 starter 而不是 bom-server？** 因为这是**可复用的基础设施能力**（多个业务 Agent 都需要），与客服的 `JevDecisionService` 同一层级——它们都是"给定一段文本做结构化判定"，只是问题域不同。

### 2.3 Agent 实体注册

```json
{
  "agent_code": "material_intelligence",
  "agent_name": "物料智能分类 Agent",
  "agent_type": "TOOL",
  "capabilities": {
    "l4_classification": true,
    "parameter_extraction": true,
    "candidate_matching": true,
    "candidate_adjudication": true
  },
  "decision_points": ["l4_classify", "is_component", "l4_confidence", "adjudicate"],
  "model_bindings": {
    "jev": "jev-latest",
    "llm_fallback": "配置的 LLM 模型（参数抽取兜底）"
  }
}
```

---

## 三、Jev 决策点设计

### 3.1 决策服务定义

参照 `JevDecisionService`（客服场景）的模式，新建 `MaterialDecisionService`（物料分类场景）：

```java
/**
 * 物料智能分类的 Jev 决策服务。
 *
 * <p>与 {@link JevDecisionService}（客服决策）平级——它们共享同一个 {@link SystemOneClient}，
 * 但各自定义自己的决策点和问题。两套决策点不会产生交叉调用。</p>
 *
 * <p><b>Speculative Fan-out</b>：L4 分类 + 非元器件检测 + 分类置信度三个决策点
 * 合并为一次 Jev 调用（一次 HTTP 请求回答三个问题），边际成本几乎为零。</p>
 */
public class MaterialDecisionService {

    // ── 决策点编码 ──
    static final String Q_L4_CLASSIFY     = "l4_classify";      // Choice
    static final String Q_IS_COMPONENT    = "is_component";     // Noul
    static final String Q_L4_CONFIDENCE   = "l4_confidence";    // Score
    static final String Q_ADJUDICATE      = "adjudicate";       // Choice

    // ── 问题定义 ──

    private static final String L4_CLASSIFY_INSTRUCTIONS =
        "根据物料名称和规格描述，判断该物料属于以下哪个产品类别。" +
        "如果无法确定或都不匹配，选择 none。";

    private static final SystemOneQuestion IS_COMPONENT = new SystemOneQuestion.Noul(
        "该描述是否指向一个具体的电子元器件（电容、电阻、IC、连接器等）？",
        "描述指向一个可以采购的具体电子元器件，有明确的电气参数或型号",
        "描述指向标签、说明书、包装物、工装、辅料，或描述过于模糊无法判断");

    private static final List<String> CONFIDENCE_LEVELS = List.of(
        "完全不确定，无法判断属于哪个类别",
        "有一定可能，但描述信息不足，不太确定",
        "比较确定，描述中有多个参数线索指向该类别",
        "非常确定，描述与该类别的典型参数完全吻合");

    private static final String ADJUDICATE_INSTRUCTIONS =
        "对比客户需求参数与各候选物料的参数，选择最匹配的一个。" +
        "如果没有完全匹配的候选，选择 none。";

    private final SystemOneClient client;
    private final MaterialIntelProperties properties;
    private final MeterRegistry meterRegistry;

    // ═══════════════════════════════════════════════
    // 决策方法
    // ═══════════════════════════════════════════════

    /**
     * 分类决策（三合一 Fan-out）：一次调用同时回答 L4 分类 + 非元器件 + 置信度。
     *
     * @param description 物料名称 + 描述/规格 + 封装（拼接成 state）
     * @param l4Candidates L4 候选 code → name 的映射（≤10 个）
     * @return 分类结果；任何失败返回 empty
     */
    public Mono<ClassificationDecision> classify(
            String description, Map<String, String> l4Candidates) {

        Map<String, SystemOneQuestion> questions = new LinkedHashMap<>();

        // Q1: L4 分类（Choice）
        Map<String, String> criteria = new LinkedHashMap<>(l4Candidates);
        criteria.put("none", "以上类别均不匹配");
        questions.put(Q_L4_CLASSIFY, new SystemOneQuestion.Choice(
            L4_CLASSIFY_INSTRUCTIONS, criteria));

        // Q2: 非元器件检测（Noul）
        questions.put(Q_IS_COMPONENT, IS_COMPONENT);

        // Q3: 分类置信度（Score）
        questions.put(Q_L4_CONFIDENCE, new SystemOneQuestion.Score(
            "对上述分类判定的确信程度", CONFIDENCE_LEVELS));

        return client.ask(description, questions, classifyTimeout())
            .map(result -> ClassificationDecision.from(result));
    }

    /**
     * 候选裁决（单独调用）：当多个等价组得分接近时，由 Jev 从中选择。
     *
     * @param context   客户参数 + 候选对比的结构化描述
     * @param candidates 候选编码 → 候选描述
     */
    public Mono<AdjudicationDecision> adjudicate(
            String context, Map<String, String> candidates) {

        Map<String, String> criteria = new LinkedHashMap<>(candidates);
        criteria.put("none", "没有完全匹配的候选");
        SystemOneQuestion question = new SystemOneQuestion.Choice(
            ADJUDICATE_INSTRUCTIONS, criteria);

        return client.ask(context, Map.of(Q_ADJUDICATE, question), adjudicateTimeout())
            .flatMap(result -> Mono.justOrEmpty(result.choice(Q_ADJUDICATE)
                .map(a -> new AdjudicationDecision(a.choice(), a.confidence(),
                    result.model(), result.latencyMs()))));
    }
}
```

### 3.2 决策结果模型

```java
/**
 * L4 分类决策结果（三合一 Fan-out 的解析结果）。
 */
public record ClassificationDecision(
    /** 选中的 L4 编码，"none" 表示无法分类 */
    String level4Code,
    /** 分类的置信度 0~1 */
    double classifyConfidence,
    /** 是否为元器件（probability ≥ 0.8 视为是） */
    boolean isComponent,
    /** 非元器件的概率 */
    double notComponentProbability,
    /** 分类确信程度（0~3 档），概率最高的那一档 */
    int confidenceLevel,
    /** 各档概率分布 */
    Map<Integer, Double> confidenceProbabilities,
    /** 实际服务的模型版本 */
    String model,
    /** 调用耗时 */
    long latencyMs
) {
    static ClassificationDecision from(SystemOneResult result) {
        // 从三个答案中组装
        var classify = result.choice("l4_classify").orElse(null);
        var component = result.noul("is_component").orElse(null);
        var confidence = result.score("l4_confidence").orElse(null);

        return new ClassificationDecision(
            classify != null ? classify.choice() : "none",
            classify != null ? classify.confidence() : 0.0,
            component != null && component.probability() >= 0.8,
            component != null ? 1.0 - component.probability() : 0.5,
            confidence != null ? confidence.mostLikelyLevel() : 0,
            confidence != null ? confidence.probabilities() : Map.of(),
            result.model(),
            result.latencyMs()
        );
    }

    /** 分类是否有效（非 none 且置信度足够） */
    public boolean isClassified() {
        return !"none".equals(level4Code) && classifyConfidence >= 0.5;
    }
}
```

### 3.3 与客服 JevDecisionService 的对比

| 维度 | 客服 `JevDecisionService` | 物料 `MaterialDecisionService` |
|------|--------------------------|-------------------------------|
| **state** | 用户消息文本 | 物料名称+描述+封装 |
| **Decision Point 1** | 意图分类 (Choice, N 个意图) | L4 分类 (Choice, ≤10 个 L4 候选) |
| **Decision Point 2** | 情绪升级 (Score, 4 档) | 分类置信度 (Score, 4 档) |
| **Decision Point 3** | — | 非元器件检测 (Noul) |
| **Fan-out 策略** | 意图+情绪合一次调用 | 分类+非元器件+置信度合一次调用 |
| **降级策略** | empty → 走旧路径不收窄 | empty → 走 LLM 兜底分类 |
| **安全性** | 安全类（情绪升级），不能误判 | 确定性类，误判在后续闸门可拦截 |

**结构完全同构**！这证明 Jev 的 System One 模型天然适合这类"给定文本做快速结构化判定"的场景。

---

## 四、处理流水线设计

### 4.1 三层处理架构

```
输入：物料名称 + 描述/规格 + 封装 + L4 候选列表
  │
  ▼
┌─────────────────────────────────────────────────────┐
│ 第一层：Jev 快速判定（~100ms，一次 HTTP 调用）         │
│                                                      │
│  Fan-out 请求：                                       │
│  ┌──────────────┐ ┌──────────────┐ ┌───────────────┐│
│  │ Q1: L4 分类   │ │ Q2: 非元器件  │ │ Q3: 分类置信度 ││
│  │ (Choice)      │ │ (Noul)       │ │ (Score)       ││
│  └──────┬───────┘ └──────┬───────┘ └───────┬───────┘│
│         └────────────────┴─────────────────┘         │
│                          │                           │
│                          ▼                           │
│          ClassificationDecision 结果                  │
│          · level4Code = "11060201"                    │
│          · isComponent = true                        │
│          · confidenceLevel = 3 (非常确定)             │
│          · classifyConfidence = 0.92                 │
└─────────────────────────┬───────────────────────────┘
                          │
                          ▼
                   ┌──────┴──────┐
              Jev 成功？          Jev 失败/熔断
                   │              │
                   ▼              ▼
┌──────────────────────┐  ┌───────────────────────────┐
│ 第二层（确定性优先）   │  │ 降级路径：LLM 完整分类     │
│                      │  │ （与 BOM V3.0 现有 L4_PARAM │
│ 2a. 确定性参数抽取    │  │  节点完全兼容）             │
│  · 正则解析已知模式   │  └───────────────────────────┘
│  · 单位换算/别名映射  │
│  · 结果结构化         │
│                      │
│ 2b. 未解析的参数？    │──否──→ 全部参数已确定性抽取 ✓
│          │           │
│         是           │
│          ▼           │
│ 2c. LLM 参数补全     │  ← 只对确定性未能解析的部分调用 LLM
│  · 输入：原始描述     │     （不再请求完整分类，只做参数抽取）
│  · 已知：L4 类别      │
│  · 输出：缺失参数值   │
└──────────┬───────────┘
           │
           ▼
┌──────────────────────────────────────────────────────┐
│ 第三层：确定性匹配                                     │
│  · 候选 SQL 查询（硬约束全匹配）                        │
│  · 评分：60(硬) + 30(软) + 10(制造商)                   │
│  · 等价组分组                                          │
│                                                       │
│  前两等价组得分差 < 10？ ──是──→ Jev 裁决 (Choice)      │
│          │                                             │
│         否                                             │
│          ▼                                             │
│  最终结果：候选列表 + 分数 + 源级别 + 置信度              │
└───────────────────────────────────────────────────────┘
```

### 4.2 Jev 分类 vs LLM 分类的降级策略

```
           Jev 可用？
              │
         ┌────┴────┐
         是        否（熔断/超时/配置关闭）
         │          │
         ▼          ▼
    Jev 分类     LLM 分类（原 L4_PARAM 节点）
    ~100ms       ~1000ms
    概率输出      自报 confidence
         │          │
         └────┬─────┘
              │
              ▼
        参数抽取（确定性优先 → LLM 补全）
              │
              ▼
        候选查询 + 评分（确定性 SQL）
              │
              ▼
        候选裁决（需要时 → Jev Choice / LLM Adjudicate）
```

**关键设计原则**：Jev 是增强层而非依赖层（与客服场景同一理念）。Jev 不可用时完整 LLM 路径仍然工作，只是更慢、更贵。

### 4.3 参数抽取的分层策略

Jev 分类成功后，我们已经知道 L4 类别 → 属性 schema，参数抽取变成**有 schema 指引的确定性解析**：

```
输入：描述 = "100nF 50V X7R ±10% 0603"
L4 属性 schema（由 Jev 分类确定）：
  capacity(CAPACITANCE), voltage(VOLTAGE), temperature(SINGLE),
  tolerance(SINGLE), encapsulation(SINGLE)

第一步：确定性正则匹配
  "100nF"  → capacity  = {value: 100, unit: "nF"}     ✓ 已解析
  "50V"    → voltage   = {value: 50, unit: "V"}        ✓ 已解析
  "X7R"    → temperature = {value: "X7R"}               ✓ 已解析
  "±10%"   → tolerance = {value: "K"} (通过别名表)       ✓ 已解析
  "0603"   → encapsulation = {value: "0603"}            ✓ 已解析

结果：5/5 属性确定性解析成功 → 不需要 LLM ！
```

**只有当确定性解析不完整时才调用 LLM 补全**，例如：

```
输入：描述 = "高频低损耗电容 100p 适用于射频电路"
确定性解析：
  capacity  = {value: 100, unit: "pF"}  ✓
  voltage   = ?                          ✗ 描述中未出现
  temperature = ?                        ✗ 需要从"高频低损耗"推断（可能是 C0G/NP0）
  tolerance = ?                          ✗ 描述中未出现

→ 对未解析的 temperature 调用 LLM："'高频低损耗'最可能对应哪个温度特性？"
```

这使得 **LLM 调用率从 100% 降至只有"描述不充分"的行才需要**，大幅降低成本和延迟。

---

## 五、Jev 适用性深度分析

### 5.1 完美匹配的四个理由

**理由一：L4 分类 ≅ 意图分类**

```
客服场景：用户说"我要退款" → 从 [consult, refund, shipping, ...] 中选一个
物料场景：描述"100nF 50V" → 从 [贴片陶瓷电容, 钽电容, 薄膜电容, ...] 中选一个
```

两者的结构完全同构——给定一段文本，从有限选项中选最匹配的一个。Choice 原语直接适用。

**理由二：概率输出 > 模型自报 confidence**

LLM 的 `l4_confidence: 0.95` 是**模型自己说的**（CLAUDE.md 记录过"模型会自信地猜错"）。而 Jev 的 confidence 是**从概率分布计算**的（`SystemOneAnswer.Score#mostLikelyLevel()` + `confidence`），衡量的是**一致性**而非模型自评的正确性。这对 L4 场景特别重要——后续裁决的触发条件（`confidence < 0.7`）需要可靠的置信度信号。

**理由三：Speculative Fan-out 完美匹配批量处理**

BOM 转换中 L4 判定是批量的（20~50 条一批）。每条需要三个判定（分类+非元器件+置信度），用传统 LLM 是 3×N 次调用。用 Jev Fan-out 是 **N 次调用**（每次三个问题），且单次调用延迟只有 ~100ms vs LLM 的 ~1s。

**理由四：降级路径天然成立**

Jev 的"永不抛错"契约（`Mono.empty()`）意味着 L4 分类可以无缝降级到 LLM。这与客服场景中"Jev 不可用时不收窄工具"完全同构。而且 L4 分类的降级比客服更安全——客服的情绪升级误判可能让愤怒用户困在智能体里出不来，而 L4 分类的误判在后续闸门（校验闸门 7.10）和人工审核环节可以被拦截。

### 5.2 需要注意的差异

| 维度 | 客服场景 | L4 物料场景 | 影响 |
|------|---------|------------|------|
| **选项数量** | 意图 ~10 个 | L4 候选 ≤10 个 | 一致，均在 Choice 上限内 |
| **选项动态性** | 意图固定（配置） | L4 候选每行不同（查出来的） | 需要**按行构造 Choice criteria**，不能全局复用同一个问题 |
| **state 长度** | 用户单条消息（短） | 物料描述（短~中，通常 < 200 字） | 一致 |
| **调用频率** | 每轮对话 1 次 | BOM 转换一次 20~50 行 × 多次批量 | **更高频**，需要关注 Jev 的 QPS 限制和成本 |
| **延迟敏感度** | 用户在等（高） | 后台批处理（低） | L4 场景可以接受更长超时 |
| **决策后果** | 安全类（情绪升级 → 转人工） | 确定性类（后续有闸门） | L4 场景的容错更高 |

**最关键的差异是"选项动态性"**：客服的意图列表是全局固定的，而 L4 的候选列表每行不同。这意味着不能缓存 `SystemOneQuestion` 对象，需要**按行动态构造**。但这在 Jev API 层面完全支持（Choice criteria 就是个 Map），只是调用方的代码组织需要适配。

### 5.3 成本估算

假设一个典型 BOM 文件 500 行，其中 100 行需要 L4 判定：

| 方案 | 调用次数 | 单次成本 | 总延迟 | 总成本 |
|------|---------|---------|--------|--------|
| **当前 LLM** | 100 (分类) + 20 (裁决) = 120 | ~$0.003/次 | ~120s (串行) | ~$0.36 |
| **Jev + 确定性** | 100 (分类 Fan-out) + 20 (裁决) + ~15 (LLM 补全) = 135 | Jev ~$0.0003/次, LLM ~$0.003/次 | ~15s | ~$0.08 |

**成本降低约 78%，延迟降低约 87%**（Jev 100 次 × 100ms ≈ 10s vs LLM 120 次 × 1s ≈ 120s，实际并发后差距更大）。

---

## 六、API 设计

### 6.1 核心接口

```java
/**
 * 物料智能分类 Agent 对外接口。
 * 
 * <p>消费方（BOM Agent、物料搜索等）通过此接口调用，
 * 不关心内部是 Jev 还是 LLM 在工作。</p>
 */
public interface MaterialClassifier {

    /**
     * 单条物料分类 + 参数抽取。
     *
     * @param request 物料描述 + L4 候选列表
     * @return 分类结果 + 抽取的参数
     */
    Mono<ClassificationResult> classify(ClassificationRequest request);

    /**
     * 批量分类（BOM 转换主路径）。
     * 内部自动按批次组织 Jev Fan-out 和并发控制。
     */
    Flux<ClassificationResult> classifyBatch(List<ClassificationRequest> requests);

    /**
     * 候选匹配（分类 + 参数抽取 + SQL 查询 + 评分 + 排序）。
     * 一步到位的完整流水线。
     */
    Mono<MatchResult> match(MatchRequest request);

    /**
     * 候选裁决（当多个等价组得分接近时）。
     */
    Mono<AdjudicationDecision> adjudicate(AdjudicationRequest request);
}
```

### 6.2 REST API（供外部系统调用）

```
POST /api/material-intel/classify          # 单条分类
POST /api/material-intel/classify/batch    # 批量分类
POST /api/material-intel/match             # 完整匹配
POST /api/material-intel/adjudicate        # 候选裁决
GET  /api/material-intel/l4-catalog        # L4 目录查询
GET  /api/material-intel/health            # 健康检查（含 Jev 熔断状态）
```

### 6.3 BOM Agent 集成变更

BOM 转换 Agent（`customer-bom-server`）**不再自建 L4 判定逻辑**，改为调用 `MaterialClassifier`：

```java
// 旧方式：BOM Agent 内部直接调用 LLM
// L4ParamNode.call(items, l4Catalog) → LLM chat completion

// 新方式：调用 Material Intelligence Agent
@Autowired
private MaterialClassifier materialClassifier;

// 在匹配流水线中
List<ClassificationRequest> requests = buildRequests(unmatchedKeys, l4Candidates);
materialClassifier.classifyBatch(requests)
    .collectList()
    .flatMap(results -> proceedToMatching(results));
```

BOM 详细设计中受影响的章节：
- **6.4 节点二（L4_PARAM）**：改为调用 `MaterialClassifier.classifyBatch()`
- **6.5 节点三（ADJUDICATE）**：改为调用 `MaterialClassifier.adjudicate()`
- **7.8 第 4 级参数匹配**：候选查询和评分逻辑移至 `CandidateQueryService`

---

## 七、配置与开关

```yaml
# application.yml
material-intel:
  jev:
    enabled: true                     # Jev 分类是否启用（false 时全走 LLM）
    classify-timeout-ms: 500          # 分类超时（批处理场景可以稍长）
    adjudicate-timeout-ms: 300        # 裁决超时
    component-threshold: 0.8          # isComponent 概率门槛
    classify-min-confidence: 0.5      # 分类最低置信度（低于此走 LLM 兜底）
  parameter-extraction:
    deterministic-first: true         # 是否优先确定性抽取（建议 true）
    llm-fallback-enabled: true        # 确定性不完整时是否 LLM 补全
  matching:
    max-candidates-per-l4: 500        # 每个 L4 类别的最大候选数
    adjudicate-score-gap: 10          # 触发裁决的等价组得分差阈值
```

---

## 八、演进路线

| 阶段 | 内容 | 预期效果 |
|------|------|---------|
| **P0：Jev 分类接入** | 实现 `MaterialDecisionService` 的 `classify()` 方法，只做 L4 分类 + 非元器件检测。LLM 路径保留作为降级 | 分类延迟从 ~1s 降至 ~100ms；成本降低 ~60% |
| **P1：确定性参数抽取** | 完善正则解析器，对已知 L4 的常见参数格式（电容/电阻/电感/IC/连接器）实现确定性抽取 | LLM 调用率从 100% 降至 ~15%（只有描述不充分的行需要） |
| **P2：Jev 裁决** | 实现 `adjudicate()` 方法，替代 ADJUDICATE LLM 节点 | 裁决延迟从 ~1s 降至 ~200ms |
| **P3：API 开放** | REST API 对外暴露，供物料搜索、来料检验等场景调用 | 物料分类能力成为平台级服务 |
| **P4：评测闭环** | 建立 L4 分类的评测集（历史已审核 BOM 作为 ground truth），接入 EvalOps | 分类准确率可量化、可回归 |

---

## 附录 A：Jev 决策点与现有 LLM 节点的映射

| BOM 设计节点 | 子功能 | Jev 替代 | 保留 LLM |
|-------------|--------|---------|---------|
| 节点一（COLUMN_MAPPING） | 列映射推断 | ✗ 不适用（需要生成映射关系） | ✓ 保留 |
| 节点二（L4_PARAM）| L4 分类 | ✓ Jev Choice | ✗ 仅作降级 |
| 节点二（L4_PARAM）| 非元器件检测 | ✓ Jev Noul | ✗ 仅作降级 |
| 节点二（L4_PARAM）| 参数抽取 | ✗ 不适用（信息提取） | ✓ 确定性 + LLM 补全 |
| 节点三（ADJUDICATE）| 候选裁决 | ✓ Jev Choice | ✗ 仅作降级 |
| 节点四（EXPLAIN）| 风险说明生成 | ✗ 不适用（需要生成文本） | ✓ 保留（默认关闭） |

**总结：5 个 LLM 调用点中，3 个可被 Jev 替代（L4 分类 + 非元器件 + 裁决），1 个可大幅减少调用（参数抽取），1 个保留（列映射）。**
