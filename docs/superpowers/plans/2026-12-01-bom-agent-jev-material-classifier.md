# Jev 物料分类集成 — 实施计划

- **日期**：2026-12-01
- **前置**：P4 Level 4 参数（✅）、starter `typesafe` 模块（✅ 已有 `SystemOneClient` / `JevCircuitBreaker`）
- **范围**：独立迭代，不绑定 P5/P6 版本号
- **状态**：📝 计划

---

## 一、背景与目标

### 1.1 为什么引入 Jev

P4 的 `LlmMaterialClassifier` 使用通用 LLM（GPT-4o）做物料四级分类。
存在三个痛点：

| 痛点 | 影响 |
|------|------|
| **延迟高**：每批 20 行需 ~3s LLM 调用 | 500 行 GRAY 需 ~75s |
| **成本高**：每次分类消耗 ~2000 input tokens | 大批量任务 LLM 费用可观 |
| **分类精度受 prompt 质量制约** | 长尾 L4（如"多层压敏电阻"）容易误判 |

**Jev（TypeSafe System One）** 是项目已接入的轻量决策引擎：
- 单次调用 < 200ms，官方 P99 < 500ms
- 原生 `Choice` 问题类型天然适合"从 L4 候选中选一个"
- 一次调用可批量提多个问题（Speculative Fan-out），边际成本低
- 已有熔断器 `JevCircuitBreaker`，失败自动降级

### 1.2 集成策略

```
  classifyBatch(requests)
       │
       ▼
  ┌──────────────────────────────────┐
  │ JevMaterialClassifier (@Primary) │
  │   ├─ JevCircuitBreaker.allowRequest()
  │   │     ├─ true  → SystemOneClient.ask() (Jev 分类)
  │   │     │          ├─ 成功 → 返回结果
  │   │     │          └─ 失败 → onFailure() + 降级到 LLM
  │   │     └─ false → 熔断打开，直接降级到 LLM
  │   └─ LlmMaterialClassifier.classifyBatch() (降级)
  └──────────────────────────────────┘
```

**关键设计决策**：
- **Jev 只做分类**（`level4_code` + `confidence` + `isComponent`），**不做参数抽取**
  - Jev 的 Choice 问题适合分类，不适合结构化参数输出
  - 参数抽取仍由 `ParameterExtractor`（确定性正则）+ LLM 兜底完成
- **LLM 在降级路径中同时做分类+参数抽取**（现有逻辑不变）
- **Jev 正常路径中，参数抽取由确定性正则完成**，仅对正则未覆盖的属性调用 LLM 补全
  - 这意味着 Jev 正常路径比纯 LLM 路径更快（Jev 分类 ~200ms + 正则抽取 ~0ms）

### 1.3 范围

| 包含 | 不包含 |
|------|--------|
| `JevMaterialClassifier implements MaterialClassifier` | Jev 管理 UI |
| `JevCircuitBreaker` 集成（复用 starter 实现） | Jev API Key 自动轮换 |
| `BomProperties.jev` 配置子节点 | Jev 自定义模型训练 |
| `@Primary` 条件装配（Jev 可用时优先） | LLM 参数抽取的 Jev 替代 |
| Jev 分类指标（成功率/延迟/熔断次数） | |
| 单元测试 + 集成测试 | |

---

## 二、现有代码分析

### 2.1 starter 中可用的 Jev 组件

| 组件 | 路径 | 用途 |
|------|------|------|
| `SystemOneClient` | `capability/typesafe/SystemOneClient.java` | 传输层 SPI：`ask(state, questions, timeout)` → `Mono<SystemOneResult>` |
| `TypeSafeSystemOneClient` | `capability/typesafe/TypeSafeSystemOneClient.java` | HTTP 实现 |
| `SystemOneQuestion.Choice` | `capability/typesafe/SystemOneQuestion.java` | 单选问题：`instructions` + `criteria(code→desc)` |
| `SystemOneAnswer.Choice` | `capability/typesafe/SystemOneAnswer.java` | 单选答案：`choice` + `confidence` |
| `SystemOneResult` | `capability/typesafe/SystemOneResult.java` | 批量结果：`model` + `answers` + `latencyMs` |
| `JevCircuitBreaker` | `capability/typesafe/JevCircuitBreaker.java` | 熔断器：`allowRequest()` / `onSuccess()` / `onFailure()` |
| `TypeSafeConfiguration` | `capability/typesafe/TypeSafeConfiguration.java` | 自动装配：`@ConditionalOnProperty("customer-work.typesafe.enabled")` |
| `TypeSafeProperties` | `infra/config/properties/TypeSafeProperties.java` | 配置：`enabled`, `apiKey`, `baseUrl`, `model`, `timeoutMs` |

### 2.2 BOM 模块现有分类体系

| 组件 | 状态 | 说明 |
|------|------|------|
| `MaterialClassifier` 接口 | ✅ | `classifyBatch(List<ClassificationRequest>) → List<ClassificationResult>` |
| `LlmMaterialClassifier` | ✅ `@Component` | 唯一实现，分类+参数抽取一体 |
| `Level4ParamMatcher` | ✅ | 注入 `MaterialClassifier`（接口），不关心实现 |
| `ClassificationRequest` | ✅ | 含 `l4Candidates: Map<String,String>` —— 恰好是 Jev Choice 的 criteria |
| `ClassificationResult` | ✅ | 含 `classificationSource` 字段，可标记 "JEV" / "LLM" |
| `BomProperties` | ✅ | 需新增 `jev` 配置子节点 |

### 2.3 Jev ↔ BOM 分类的映射关系

| BOM 概念 | Jev 对应 |
|----------|----------|
| `ClassificationRequest.l4Candidates` (`Map<code, name>`) | `SystemOneQuestion.Choice.criteria` (`Map<code, desc>`) |
| `ClassificationResult.level4Code` | `SystemOneAnswer.Choice.choice` |
| `ClassificationResult.l4Confidence` | `SystemOneAnswer.Choice.confidence` |
| `ClassificationResult.isComponent` | 通过额外 `Noul` 问题或 `Choice` 中增加 "none" 选项 |
| 一行物料的描述+封装 | `SystemOneClient.ask()` 的 `state` 参数 |

---

## 三、详细任务

---

### Task 1: BomProperties 新增 Jev 配置

**Files:**
- Modify: `config/BomProperties.java`
- Modify: `application.yml`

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
}
```

- [ ] Step 1: 在 `BomProperties.java` 新增 `JevClassification` 内部类 + `jev` 字段
- [ ] Step 2: 在 `application.yml` 新增 `bom.jev.*` 配置（默认启用）

---

### Task 2: JevMaterialClassifier 核心实现

**Files:**
- Create: `enhance/param/JevMaterialClassifier.java`

**核心逻辑**：

```java
@Slf4j
@RequiredArgsConstructor
public class JevMaterialClassifier implements MaterialClassifier {

    private final SystemOneClient systemOneClient;
    private final LlmMaterialClassifier llmFallback;
    private final JevCircuitBreaker circuitBreaker;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    @Override
    public List<ClassificationResult> classifyBatch(List<ClassificationRequest> requests) {
        if (!bomProperties.getJev().isEnabled()) {
            return llmFallback.classifyBatch(requests);
        }

        if (!circuitBreaker.allowRequest()) {
            log.warn("Jev circuit breaker open, falling back to LLM");
            return llmFallback.classifyBatch(requests);
        }

        try {
            List<ClassificationResult> results = classifyWithJev(requests);
            circuitBreaker.onSuccess();
            return results;
        } catch (Exception e) {
            boolean tripped = circuitBreaker.onFailure();
            if (tripped) log.error("Jev classification failed, circuit breaker tripped", e);
            else log.warn("Jev classification failed, falling back to LLM", e);
            return llmFallback.classifyBatch(requests);
        }
    }
}
```

**Jev 分类流程**：

1. **构建问题**：每行一个 `Choice` 问题
   - `state`：描述 + 封装 + 客户物料名
   - `criteria`：`l4Candidates` + `"none" → "非以上分类或非元器件"`
   - `instructions`：固定文案"判断该物料属于哪个四级分类"
2. **批量调用**：`systemOneClient.ask()` 一次最多 `batchSize` 个问题
3. **解析结果**：`SystemOneAnswer.Choice` → `ClassificationResult`
   - `choice = "none"` → `isComponent = false`
   - `confidence < minConfidence` → 降级到 LLM 处理该行

**关键实现细节**：

- Jev `ask()` 返回 `Mono<SystemOneResult>`，需要 `.block(timeout)` 转同步
  （`classifyBatch` 是同步接口，调用方 `Level4ParamMatcher` 在 worker 线程中）
- Jev 只做分类，不返回 `normAttrs`；`classificationSource` 标记为 `"JEV"`
- 低置信度行不走降级，标记为 `level4Code = "none"` 让后续流程跳过
  （避免对单行降级触发 LLM 调用，粒度是全批或不降级）

- [ ] Step 1: 创建 `JevMaterialClassifier.java` 骨架
- [ ] Step 2: 实现 `classifyWithJev()`：构建 Choice 问题 → 调用 → 解析
- [ ] Step 3: 实现熔断降级逻辑：`allowRequest()` → try/catch → `onSuccess()/onFailure()`

---

### Task 3: 条件装配 — BomJevConfiguration

**Files:**
- Create: `config/BomJevConfiguration.java`

**说明**：
当 starter 的 `customer-work.typesafe.enabled=true` 且 `bom.jev.enabled=true` 时，
装配 `JevMaterialClassifier` 为 `@Primary` 的 `MaterialClassifier` Bean，
替换默认的 `LlmMaterialClassifier`。

```java
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "bom.jev", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(SystemOneClient.class)
public class BomJevConfiguration {

    @Bean
    @Primary
    public MaterialClassifier jevMaterialClassifier(
            SystemOneClient systemOneClient,
            LlmMaterialClassifier llmFallback,
            BomProperties bomProperties,
            ObjectMapper objectMapper) {
        JevCircuitBreaker breaker = new JevCircuitBreaker(
                bomProperties.getJev().getCircuitBreakerFailureThreshold(),
                bomProperties.getJev().getCircuitBreakerOpenDurationMs(),
                System::currentTimeMillis);
        return new JevMaterialClassifier(
                systemOneClient, llmFallback, breaker, bomProperties, objectMapper);
    }
}
```

**装配矩阵**：

| `typesafe.enabled` | `bom.jev.enabled` | 生效的 MaterialClassifier |
|---------------------|--------------------|---------------------------|
| `true` | `true`（默认） | `JevMaterialClassifier`（@Primary，降级到 LLM） |
| `true` | `false` | `LlmMaterialClassifier`（原有） |
| `false` | 任意 | `LlmMaterialClassifier`（无 SystemOneClient Bean） |

- [ ] Step 1: 创建 `BomJevConfiguration.java`
- [ ] Step 2: `LlmMaterialClassifier` 确保不带 `@Primary`（当前不带，确认即可）
- [ ] Step 3: 验证 `@ConditionalOnBean(SystemOneClient.class)` 在 Jev 未启用时不装配

---

### Task 4: LlmNode 枚举 + 指标

**Files:**
- Modify: `domain/enums/LlmNode.java`（新增 `JEV_CLASSIFY` 或在现有指标中标记来源）
- Modify: `llm/BomModelGateway.java`（可选：Jev 调用不走 BomModelGateway，只记指标）

**说明**：
Jev 调用不经过 `BomModelGateway`（走 `SystemOneClient`），但需要记录调用指标。
两种方案：

- **方案 A**（推荐）：在 `JevMaterialClassifier` 中直接写 `bom_llm_call` 记录，
  `node = "JEV_CLASSIFY"`，`model` 取 `SystemOneResult.model()`
- **方案 B**：新建独立的 Jev 调用日志表

选方案 A，复用现有 `bom_llm_call` 表。

- [ ] Step 1: `LlmNode` 新增 `JEV_CLASSIFY`
- [ ] Step 2: `JevMaterialClassifier` 中写 `bom_llm_call` 记录

---

### Task 5: 单元测试

**Files:**
- Create: `test/.../enhance/param/JevMaterialClassifierTest.java` — 10 cases

**测试用例**：

1. `jevEnabled_success_returnsJevResult` — Jev 正常返回，标记 source=JEV
2. `jevEnabled_lowConfidence_treatedAsNone` — 低置信度视为未分类
3. `jevDisabled_fallbackToLlm` — `bom.jev.enabled=false` 时直接走 LLM
4. `circuitBreakerOpen_fallbackToLlm` — 熔断打开，降级 LLM
5. `jevFails_fallbackToLlm` — Jev 调用异常，降级 LLM
6. `jevFails_circuitBreakerTrips` — 连续失败触发熔断
7. `circuitBreakerHalfOpen_success_closes` — 半开探测成功恢复
8. `noneChoice_isComponentFalse` — Jev 返回 "none"，isComponent=false
9. `batchSplit_multipleCalls` — 超过 batchSize 拆分多次调用
10. `emptyRequests_emptyResults` — 空请求返回空

- [ ] Step 1: 创建 `JevMaterialClassifierTest.java`，mock `SystemOneClient` + `LlmMaterialClassifier`
- [ ] Step 2: 测试熔断器行为（使用 `JevCircuitBreaker` 实例，注入可控时钟）

---

### Task 6: 集成测试

**Files:**
- Create: `test/.../enhance/param/JevClassifierIntegrationTest.java` — 6 cases

**测试用例**：

1. `jevResult_level4Code_matchesCandidates` — 返回的 L4 编码在候选中
2. `jevResult_classificationSource_isJEV` — classificationSource = "JEV"
3. `jevResult_normAttrs_empty` — Jev 分类不带参数（由 ParameterExtractor 后续处理）
4. `fallbackResult_classificationSource_isLLM` — 降级后 source = "LLM"
5. `configMatrix_jevDisabled_usesLlm` — 配置矩阵验证
6. `configMatrix_noSystemOneClient_usesLlm` — 无 Jev Bean 时用 LLM

---

### Task 7: 编译 + 全量测试 + 提交

- [ ] Step 1: `mvn compile` 编译通过
- [ ] Step 2: 运行 Jev 新增测试（~16 cases）
- [ ] Step 3: 运行 P1~P5 回归测试（180 cases）
- [ ] Step 4: 全量通过后 `git commit`

---

## 四、依赖关系

```
Task 1 (配置)  ─┐
                ├──→ Task 2 (JevMaterialClassifier) ──→ Task 3 (装配)
                │                                          │
Task 4 (枚举)  ─┘                                         │
                                                           │
                      Task 5 (单元测试) ◄──────────────────┤
                      Task 6 (集成测试) ◄──────────────────┤
                      Task 7 (编译/测试/提交) ◄────────────┘
```

---

## 五、Jev 问题构建示例

### 单行物料的 Jev Choice 问题

```json
{
  "state": "描述: 100nF ±10% 50V X7R 0603 | 封装: 0603 | 物料名: GRM188R71H104KA93D",
  "questions": {
    "classify_ROW001": {
      "type": "choice",
      "instructions": "判断该物料属于以下哪个四级分类。如无法判断或该物料不是电子元器件，选 none。",
      "criteria": {
        "11060201": "贴片陶瓷电容",
        "11060301": "贴片钽电容",
        "11060401": "贴片铝电解电容",
        "none": "无法判断或非电子元器件"
      }
    }
  }
}
```

### Jev 返回

```json
{
  "model": "jev-1.13.0",
  "answers": {
    "classify_ROW001": {
      "type": "choice",
      "choice": "11060201",
      "confidence": 0.97
    }
  },
  "latencyMs": 148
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
    .normAttrs(Map.of())     // Jev 不抽取参数
    .missingHard(List.of())
    .llmCallId(jevCallRecordId)
    .build();
```

---

## 六、风险与应对

| 风险 | 影响 | 应对 |
|------|------|------|
| Jev API 未开通或 Key 未配 | 无法装配，自动降级 LLM | `@ConditionalOnBean(SystemOneClient.class)` 保护 |
| Jev 对电子元器件分类精度不足 | 误分类率可能高于 prompt-tuned LLM | 低置信度阈值 `minConfidence=0.5`，低于则不采信 |
| Jev 超时导致批量任务变慢 | 比纯 LLM 更慢（Jev 超时 + LLM 降级） | 熔断器 3 次失败后 30s 内全部直接走 LLM |
| Jev 返回的 choice 不在候选中 | 无效 L4 编码 | 验证 choice 在 candidates 中，否则视为 "none" |
| `Mono.block()` 在 reactive 线程池 | 阻塞 reactor 线程 | BOM worker 是独立线程池，非 reactor，block 安全 |
| `bom_llm_call` 表 `model` 列太短 | Jev 模型名可能较长 | VARCHAR(64) 足够（Jev 模型名如 "jev-1.13.0"） |

---

## 七、文件清单

### 新增文件（4）

| # | 文件路径 | 说明 |
|---|----------|------|
| 1 | `enhance/param/JevMaterialClassifier.java` | Jev 分类器（含熔断降级） |
| 2 | `config/BomJevConfiguration.java` | 条件装配（@Primary + @ConditionalOnBean） |
| 3 | `test/.../JevMaterialClassifierTest.java` | 10 cases |
| 4 | `test/.../JevClassifierIntegrationTest.java` | 6 cases |

### 修改文件（3）

| # | 文件路径 | 修改内容 |
|---|----------|----------|
| 1 | `config/BomProperties.java` | +JevClassification 内部类 |
| 2 | `domain/enums/LlmNode.java` | +JEV_CLASSIFY |
| 3 | `application.yml` | +bom.jev.* 配置 |

---

## 八、性能预期

| 场景 | 延迟（500 行 GRAY） | LLM 调用 |
|------|---------------------|----------|
| **现有 LLM-only** | ~75s（25 批 × 3s） | 25 次 |
| **Jev 正常** | ~5s（25 批 × 200ms） | 0 次（正则抽取参数） |
| **Jev 降级** | ~75s + 首批超时惩罚 | 25 次（同现有） |
| **Jev 熔断后** | ~75s（同现有，无超时惩罚） | 25 次 |

Jev 正常路径预计 **15 倍加速**（75s → 5s），且零 LLM token 消耗。
