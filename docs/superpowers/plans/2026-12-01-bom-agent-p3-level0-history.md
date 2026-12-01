# P3 Level 0 历史确认复用 — 实施计划

- **日期**：2026-12-01
- **前置**：P1 编排 MVP（已完成）、P2 AI 列映射（已完成）
- **设计来源**：`BomConversion/BOM转换Agent详细设计.md` V3.2 §7.6 (第 0 级历史确认)
- **状态**：✅ 计划已完成

---

## 一、背景与目标

### 1.1 什么是 Level 0 历史确认

在 BOM 匹配流程中，现有 BOM 匹配服务执行第 1~3 级确定性匹配（编码映射/MPN/AVL）。
对于未匹配行（GRAY 行），用户在审核工作簿中手动确认、改选或指定料号。

**Level 0 是 Agent 自建的「历史确认复用」增强**：将审核确认过的映射关系沉淀到 `bom_match_history` 表，
下次同客户/同物料出现时直接复用，无需重复人工审核。

### 1.2 核心流程

```
                                 ┌──────────────────────────┐
                                 │   bom_match_history 表    │
                                 │  (审核确认沉淀，按租户隔离) │
                                 └─────────┬────────────────┘
                                           │
  ┌────────────────┐              ┌────────▼────────┐
  │ ASSEMBLING 步骤 │   GRAY行    │  Level0History   │  命中 → 写入
  │ 拉取L1~3结果   ├────────────►│  Matcher         ├──► bom_match_candidate
  │ GREEN/GRAY标记  │              │  (按客户料号/MPN) │      source='HISTORY'
  └────────────────┘              └────────┬────────┘
                                           │
                                  未命中行保持 GRAY
```

**两个触发点**：
1. **读取**（HISTORY_DET 步骤）：ASSEMBLING 完成后，对 GRAY 行查 `bom_match_history`，命中则写 `bom_match_candidate` + 升级 `bom_match_result`
2. **写入**（审核沉淀）：REVIEW_PROCESSING 完成时，确认/改选/指定的行写入 `bom_match_history`

### 1.3 P3 范围

| 包含 | 不包含 |
|------|--------|
| `Level0HistoryMatcher`：查历史 + 写候选 | Level 4 参数匹配（P4） |
| `HistorySettler`：审核确认后沉淀 | 完整审核工作簿 Excel 生成/回收（P6） |
| HISTORY_DET 步骤：编排器注册 | MPN 归一化增强（P5） |
| `bom_match_history` 读写 + 失效机制 | 交叉校验（P5） |
| 单元测试 + H2 集成测试 | 风险分级增强（P5） |
| 升级 GRAY→GREEN 结果行 | 前端审核 UI |

---

## 二、现有代码分析

### 2.1 已有基础设施

| 组件 | 状态 | 文件 |
|------|------|------|
| `BomMatchHistoryDO` | ✅ P0 已创建 | `domain/entity/BomMatchHistoryDO.java` |
| `BomMatchHistoryMapper` | ✅ P0 已创建 | `mapper/BomMatchHistoryMapper.java` |
| `bom_match_history` DDL | ✅ V1 迁移已包含 | `V1__init_agent_core_tables.sql` |
| `BomMatchCandidateDO` | ✅ P0 已创建 | `domain/entity/BomMatchCandidateDO.java` |
| `BomMatchCandidateMapper` | ✅ P0 已创建 | `mapper/BomMatchCandidateMapper.java` |
| `BomMatchResultDO` | ✅ P0 已创建 | `domain/entity/BomMatchResultDO.java` |
| `BomMatchResultMapper` | ✅ P0 已创建 | `mapper/BomMatchResultMapper.java` |
| `BomReviewDO` / `BomReviewLineDO` | ✅ P0 已创建 | `domain/entity/BomReview*.java` |
| `MatchSource.HISTORY` | ✅ P0 已定义 | `domain/enums/MatchSource.java` (priority=1) |
| `enhance/` 包 | 📂 空包（package-info） | `enhance/package-info.java` |
| `AssemblingStepHandler` | ✅ P1 已实现 | `pipeline/steps/AssemblingStepHandler.java` |

### 2.2 状态机扩展需求

当前 `BomJobStateMachine` 路径：
```
MATCHING_DET → ASSEMBLING → REVIEW_READY
```

P3 在 ASSEMBLING 和 REVIEW_READY 之间插入 HISTORY_DET 步骤：
```
MATCHING_DET → ASSEMBLING → HISTORY_DET → REVIEW_READY
```

需要修改：
- `TRANSITIONS`：ASSEMBLING 的出口从 `REVIEW_READY` 改为 `HISTORY_DET`；新增 `HISTORY_DET → REVIEW_READY`
- `WORKER_STEP_HANDLERS`：注册 `historyDetStepHandler`
- `AssemblingStepHandler`：返回 `StepResult.success("HISTORY_DET")` 而非 `"REVIEW_READY"`

### 2.3 `EarlyBomRow` 可用的匹配键

从 `EarlyBomPageResponse.EarlyBomRow` 中可以提取用于历史匹配的字段：

| 字段 | 匹配键用途 | 对应 `bom_match_history` 列 |
|------|-----------|---------------------------|
| `custMaterialNo` | 客户物料编码 | `cust_material_no` |
| `mpnA` | 客户提供的 MPN | `mpn_norm`（归一化后） |
| `custNo` | 客户编码 | `customer_code` |
| `description` + `wrapper` | 描述+封装哈希 | `desc_hash` |

---

## 三、任务分解

### Task 1：Level0HistoryMatcher（读取 — 查历史 + 写候选）

**目标**：在 HISTORY_DET 步骤中，对 ASSEMBLING 产出的 GRAY 行查询历史沉淀，命中则写入候选。

**文件**：`enhance/Level0HistoryMatcher.java`（新建）

**输入**：
- `jobId`：当前任务 ID
- `customerCode`：客户编码
- GRAY 行列表（从 `bom_match_result` 查询 `match_status=0`）

**处理逻辑**：
```java
// 对每一行 GRAY 结果
for (BomMatchResultDO result : grayResults) {
    // 1. 查历史：先按客户物料编码，再按 MPN
    BomMatchHistoryDO history = findValidHistory(customerCode, result);

    if (history != null) {
        // 2. 写候选
        BomMatchCandidateDO candidate = new BomMatchCandidateDO();
        candidate.setJobId(jobId);
        candidate.setExtRowId(result.getExtRowId());
        candidate.setMaterialCode(history.getMaterialCode());
        candidate.setSource("HISTORY");
        candidate.setSourceDetail(buildSourceDetail(history));
        candidate.setBaseScore(new BigDecimal(100));
        candidateMapper.insert(candidate);

        // 3. 升级结果行
        result.setMaterialCode(history.getMaterialCode());
        result.setCandidateId(candidate.getId());
        result.setSource("HISTORY");
        result.setMatchStatus(1);
        result.setRiskLevel("GREEN");
        result.setReasonCodes("[\"R_HIST\"]");
        result.setReasonText("历史确认复用: " + history.getDecision());
        resultMapper.updateById(result);
    }
}
```

**历史查找优先级**（三级递降）：

| 优先级 | 匹配键 | 命中后风险等级 | 是否需用户再确认 | 原因代码 |
|--------|--------|---------------|-----------------|---------|
| 1（最高） | `customer_code` + `cust_material_no` | **GREEN** | 否（自动确认） | `R_HIST` |
| 2 | `customer_code` + `mpn_norm` | **GREEN** | 否（自动确认） | `R_HIST_MPN` |
| 3（最低） | `customer_code` + `desc_hash` | **YELLOW** ⚠️ | **是（需用户确认）** | `R_HIST_DESC` |

> **第 3 级设计说明**：描述匹配属于"模糊匹配"——同一描述文字可能对应不同物料（不同封装/精度/电压等级），
> 仅凭描述文本一致不能确保料号正确，因此命中后**不升级为 GREEN**，而是标记为 **YELLOW（黄色风险）**，
> 附带"历史描述匹配，请确认"提示，用户在审核环节需明确确认或改选。
>
> `desc_hash` 计算方式：`SHA-1(normalize(description) + "|" + normalize(wrapper))`，
> 即描述+封装归一化后拼接取哈希，保证同一物料在不同格式下的描述可以命中。

**匹配逻辑伪码**：
```java
// 对每一行 GRAY 结果，按优先级依次尝试
BomMatchHistoryDO history = null;
String matchBy = null;

// 优先级 1: 客户物料编码（精确匹配 → GREEN）
if (hasText(custMaterialNo)) {
    history = findByCustMaterialNo(customerCode, custMaterialNo);
    matchBy = "CUST_NO";
}

// 优先级 2: MPN（精确匹配 → GREEN）
if (history == null && hasText(mpnA)) {
    history = findByMpnNorm(customerCode, normalize(mpnA));
    matchBy = "MPN";
}

// 优先级 3: 描述+封装哈希（模糊匹配 → YELLOW，需用户确认）
if (history == null && hasText(description)) {
    String descHash = computeDescHash(description, wrapper);
    history = findByDescHash(customerCode, descHash);
    matchBy = "DESC";
}

if (history != null) {
    // 写候选
    writeCandidateAndUpdateResult(result, history, matchBy);
}
```

```java
// 根据匹配方式决定风险等级
private void writeCandidateAndUpdateResult(BomMatchResultDO result,
        BomMatchHistoryDO history, String matchBy) {
    // ... 写 candidate ...

    if ("DESC".equals(matchBy)) {
        // 描述匹配：YELLOW 风险，需用户确认
        result.setRiskLevel("YELLOW");
        result.setMatchStatus(1);
        result.setReasonCodes("[\"R_HIST_DESC\"]");
        result.setReasonText("历史描述匹配（请确认）: " + history.getDecision());
    } else {
        // 客户物料编码 / MPN 匹配：GREEN，自动确认
        result.setRiskLevel("GREEN");
        result.setMatchStatus(1);
        String code = "CUST_NO".equals(matchBy) ? "R_HIST" : "R_HIST_MPN";
        result.setReasonCodes("[\"" + code + "\"]");
        result.setReasonText("历史确认复用: " + history.getDecision());
    }
    resultMapper.updateById(result);
}
```

**方法签名**：
```java
public HistoryMatchSummary matchFromHistory(Long jobId, String customerCode)
```

**返回值**：
```java
@Data
public class HistoryMatchSummary {
    private int totalGrayRows;
    private int matchedByHistory;
    private int matchedByCustNo;     // GREEN
    private int matchedByMpn;        // GREEN
    private int matchedByDesc;       // YELLOW（需用户确认）
}
```

**desc_hash 计算方法**（`Level0HistoryMatcher` 内部）：
```java
/**
 * 计算描述+封装归一化哈希。
 * <p>归一化：小写、去首尾空白、去多余空格、去全角/半角差异后，
 * description + "|" + wrapper 拼接取 SHA-1。</p>
 */
static String computeDescHash(String description, String wrapper) {
    String norm = normalize(description) + "|" + normalize(wrapper);
    return sha1(norm);
}
```

**验收标准**：
- [ ] 按客户物料编码查到有效历史记录时，写入 candidate + 升级 result 为 **GREEN**
- [ ] 按 MPN 查到时，升级为 **GREEN**（优先级低于客户物料编码）
- [ ] 按描述哈希查到时，升级为 **YELLOW**（需用户确认），reason 标记 `R_HIST_DESC`
- [ ] 三级优先级递降：有更高优先级命中时不走低优先级
- [ ] `is_valid=false` 的历史记录不参与匹配
- [ ] 一行只取一条最新历史记录，不重复匹配
- [ ] 返回分类统计（GREEN/YELLOW 分开计数）

---

### Task 2：HistoryDetStepHandler（编排步骤）

**目标**：在 ASSEMBLING 之后、REVIEW_READY 之前，执行 Level 0 历史匹配。

**文件**：`pipeline/steps/HistoryDetStepHandler.java`（新建）

**处理逻辑**：
```java
@Override
public StepResult execute(BomJobDO job) {
    HistoryMatchSummary summary = level0HistoryMatcher.matchFromHistory(
        job.getId(), job.getCustomerCode());

    // 更新 progress
    Map<String, Object> progress = readProgress(job);
    progress.put("historyMatch", Map.of(
        "totalGray", summary.getTotalGrayRows(),
        "matched", summary.getMatchedByHistory(),
        "byCustNo", summary.getMatchedByCustNo(),
        "byMpn", summary.getMatchedByMpn(),
        "byDesc", summary.getMatchedByDesc(),
        "yellowRows", summary.getMatchedByDesc()  // 描述匹配产生的 YELLOW 行数
    ));
    job.setProgress(objectMapper.writeValueAsString(progress));

    // 更新 stats：GREEN 增量 = 客户物料编码 + MPN，YELLOW 增量 = 描述匹配
    Map<String, Object> stats = readStats(job);
    int greenInc = summary.getMatchedByCustNo() + summary.getMatchedByMpn();
    int yellowInc = summary.getMatchedByDesc();
    stats.put("historyMatchedRows", summary.getMatchedByHistory());
    stats.put("historyYellowRows", yellowInc);
    long previousGray = stats.get("grayRows") != null ? ((Number) stats.get("grayRows")).longValue() : 0;
    stats.put("grayRows", previousGray - summary.getMatchedByHistory());
    stats.put("greenRows", ((Number) stats.getOrDefault("greenRows", 0L)).longValue() + greenInc);
    stats.put("yellowRows", ((Number) stats.getOrDefault("yellowRows", 0L)).longValue() + yellowInc);
    job.setStats(objectMapper.writeValueAsString(stats));

    jobMapper.updateById(job);
    log.info("job {} history match: {}/{} gray rows matched",
        job.getJobUuid(), summary.getMatchedByHistory(), summary.getTotalGrayRows());

    return StepResult.success("REVIEW_READY");
}
```

**验收标准**：
- [ ] ASSEMBLING → HISTORY_DET → REVIEW_READY 路径可走通
- [ ] 无 GRAY 行时快速跳过
- [ ] 更新 job.progress 和 job.stats

---

### Task 3：状态机扩展

**目标**：在 `BomJobStateMachine` 中注册 HISTORY_DET 步骤。

**文件修改**：
- `pipeline/BomJobStateMachine.java`

**变更点**：

```java
// TRANSITIONS 变更：
Map.entry("ASSEMBLING",    Set.of("HISTORY_DET", "FAILED")),  // 原来是 REVIEW_READY
// 新增：
Map.entry("HISTORY_DET",   Set.of("REVIEW_READY", "FAILED")),

// WORKER_STEP_HANDLERS 新增：
"HISTORY_DET",   "historyDetStepHandler"
```

```java
// AssemblingStepHandler 变更：
return StepResult.success("HISTORY_DET");  // 原来是 "REVIEW_READY"
```

**验收标准**：
- [ ] `canTransition("ASSEMBLING", "HISTORY_DET")` 返回 true
- [ ] `canTransition("HISTORY_DET", "REVIEW_READY")` 返回 true
- [ ] `isWorkerStep("HISTORY_DET")` 返回 true

---

### Task 4：HistorySettler（写入 — 审核后沉淀）

**目标**：审核完成时，将确认/改选/指定的行写入 `bom_match_history`。

**文件**：`enhance/HistorySettler.java`（新建）

**输入**：
- `BomReviewDO` review：审核提交
- `List<BomReviewLineDO>` lines：逐行审核结论
- `BomJobDO` job：关联任务

**处理逻辑**：
```java
public int settle(BomJobDO job, BomReviewDO review, List<BomReviewLineDO> lines) {
    int settled = 0;
    for (BomReviewLineDO line : lines) {
        // 只沉淀 CONFIRM / PICK_2 / PICK_3 / SPECIFY
        if (!isSettleableDecision(line.getDecision())) continue;

        BomMatchResultDO result = resultMapper.selectById(line.getResultId());
        if (result == null) continue;

        // 获取原始 EarlyBom 行信息（用于提取客户物料编码/MPN）
        // 需要从 job.stats 获取 importNo，从 result.extRowId 获取行数据
        // 或者在 bom_match_result 中增加冗余字段

        BomMatchHistoryDO history = new BomMatchHistoryDO();
        history.setTenantId(job.getTenantId());
        history.setCustomerCode(job.getCustomerCode());
        history.setRuleType("default");
        history.setCustMaterialNo(extractCustMaterialNo(result));
        history.setMpnNorm(extractMpnNorm(result));
        history.setDescHash(computeDescHash(result.getDescription(), result.getWrapper()));
        history.setMaterialCode(determineFinalCode(line, result));
        history.setDecision(mapDecision(line.getDecision()));
        history.setOriginalCode(result.getMaterialCode());
        history.setOriginalSource(result.getSource());
        history.setJobId(job.getId());
        history.setReviewerId(review.getReviewerId());
        history.setConfirmedAt(LocalDateTime.now());
        history.setIsValid(true);

        historyMapper.insert(history);
        settled++;
    }
    return settled;
}
```

**关键决策 — `bom_match_result` 需要冗余客户侧字段**：

历史沉淀需要客户物料编码和 MPN 作为匹配键。这些数据来自 `EarlyBomRow`，但当前 `BomMatchResultDO` 只存了 `extRowId`（指向匹配服务中的行 ID），没有冗余客户侧字段。

**方案**：在 `BomMatchResultDO` 增加 3 个冗余字段（Flyway V3 迁移）：
```sql
ALTER TABLE bom_match_result ADD COLUMN cust_material_no VARCHAR(128) DEFAULT NULL;
ALTER TABLE bom_match_result ADD COLUMN mpn_a VARCHAR(255) DEFAULT NULL;
ALTER TABLE bom_match_result ADD COLUMN description VARCHAR(512) DEFAULT NULL;
```

在 `AssemblingStepHandler.convertRow()` 中填充这些字段（P1 代码修改）。

**验收标准**：
- [ ] CONFIRM 行写入历史（`decision=CONFIRM`）
- [ ] PICK_2/PICK_3 行写入历史（`decision=PICK`，`material_code=选中的候选`）
- [ ] SPECIFY 行写入历史（`decision=SPECIFY`，`material_code=指定的料号`）
- [ ] REJECT/NONE 行不写入历史
- [ ] 同一 `(job_id, result_id)` 重复审核时覆盖（幂等）
- [ ] `is_valid=true`

---

### Task 5：Flyway V3 迁移 + BomMatchResultDO 字段扩展

**目标**：给 `bom_match_result` 增加客户侧冗余字段，支持历史沉淀提取匹配键。

**文件**：
- `db/migration/V3__match_result_customer_fields.sql`（新建）
- `domain/entity/BomMatchResultDO.java`（修改）
- `pipeline/steps/AssemblingStepHandler.java`（修改 `convertRow()`）

**迁移 SQL**：
```sql
-- 历史沉淀需要客户侧字段作为匹配键，从 EarlyBom 冗余到 Agent 结果表
ALTER TABLE bom_match_result ADD COLUMN cust_material_no VARCHAR(128) DEFAULT NULL COMMENT '客户物料编码（冗余）';
ALTER TABLE bom_match_result ADD COLUMN mpn_a VARCHAR(255) DEFAULT NULL COMMENT '客户MPN（冗余）';
ALTER TABLE bom_match_result ADD COLUMN description VARCHAR(512) DEFAULT NULL COMMENT '描述/规格（冗余）';
ALTER TABLE bom_match_result ADD COLUMN wrapper VARCHAR(128) DEFAULT NULL COMMENT '封装（冗余）';
CREATE INDEX idx_result_cust_no ON bom_match_result (job_id, cust_material_no);

-- bom_match_history 补充 desc_hash 条件索引（Level 0 第 3 级匹配键）
CREATE INDEX idx_history_desc ON bom_match_history (customer_code, desc_hash);
```

**AssemblingStepHandler 变更**：
```java
private BomMatchResultDO convertRow(BomJobDO job, EarlyBomPageResponse.EarlyBomRow row) {
    BomMatchResultDO r = new BomMatchResultDO();
    // ... 现有代码 ...

    // P3 新增：冗余客户侧字段，供历史沉淀使用
    r.setCustMaterialNo(row.getCustMaterialNo());
    r.setMpnA(row.getMpnA());
    r.setDescription(row.getDescription());
    r.setWrapper(row.getWrapper());

    return r;
}
```

**验收标准**：
- [ ] V3 迁移脚本可重复执行（`ALTER TABLE ... ADD COLUMN ... DEFAULT NULL` 安全）
- [ ] `BomMatchResultDO` 新增 4 个字段，`@Data` 自动生成 getter/setter
- [ ] `AssemblingStepHandler.convertRow()` 填充新字段
- [ ] 编译通过

---

### Task 6：历史失效机制

**目标**：提供历史记录失效的能力（物料状态变更时标记 `is_valid=false`）。

**文件**：`enhance/HistoryInvalidator.java`（新建）

**两种失效场景**：

1. **手动失效**：管理员标记某条历史为无效（API）
2. **批量状态失效**：物料生命周期变更时（计划任务 / 外部触发）

```java
@Component
@RequiredArgsConstructor
public class HistoryInvalidator {

    private final BomMatchHistoryMapper historyMapper;

    /**
     * 手动失效单条历史。
     */
    public void invalidate(Long historyId, String reason) {
        BomMatchHistoryDO history = historyMapper.selectById(historyId);
        if (history != null && history.getIsValid()) {
            history.setIsValid(false);
            history.setInvalidReason(reason);
            historyMapper.updateById(history);
        }
    }

    /**
     * 批量失效：给定一批物料编码，把对应历史记录标记为无效。
     * <p>典型场景：物料状态从 AP → DISCONT，历史记录不应再被复用。</p>
     */
    public int invalidateByMaterialCodes(List<String> materialCodes, String reason) {
        if (materialCodes == null || materialCodes.isEmpty()) return 0;
        return historyMapper.update(null,
            new LambdaUpdateWrapper<BomMatchHistoryDO>()
                .in(BomMatchHistoryDO::getMaterialCode, materialCodes)
                .eq(BomMatchHistoryDO::getIsValid, true)
                .set(BomMatchHistoryDO::getIsValid, false)
                .set(BomMatchHistoryDO::getInvalidReason, reason));
    }
}
```

**验收标准**：
- [ ] `invalidate(id, reason)` 把单条记录标记为 `is_valid=false`
- [ ] `invalidateByMaterialCodes(codes, reason)` 批量失效
- [ ] 已失效记录不会被 `Level0HistoryMatcher` 命中

---

### Task 7：单元测试

**文件**：
- `test/.../enhance/Level0HistoryMatcherTest.java`（新建）
- `test/.../enhance/HistorySettlerTest.java`（新建）
- `test/.../enhance/HistoryInvalidatorTest.java`（新建）

**Level0HistoryMatcherTest 用例**：
1. `matchByCustMaterialNo_green` — 客户物料编码精确命中 → GREEN
2. `matchByMpn_green` — MPN 命中 → GREEN
3. `matchByDescHash_yellow` — 描述+封装哈希命中 → **YELLOW**（需用户确认）
4. `custMaterialNo_takePriority_overMpn` — 两种键同时匹配时取客户物料编码（GREEN）
5. `custMaterialNo_takePriority_overDesc` — 客户物料编码优先于描述匹配
6. `mpn_takePriority_overDesc` — MPN 优先于描述匹配
7. `descMatch_reasonCode_R_HIST_DESC` — 描述匹配的 reasonCode 为 `R_HIST_DESC`
8. `invalidHistory_notMatched` — `is_valid=false` 的不命中
9. `multipleHistories_takeLatest` — 多条命中时取最新的 `confirmed_at`
10. `noGrayRows_returnZero` — 无 GRAY 行快速跳过
11. `differentCustomer_notMatched` — 不同客户的历史不串
12. `summaryCountsByMatchType` — 返回统计正确区分 byCustNo/byMpn/byDesc

**HistorySettlerTest 用例**：
1. `confirmDecision_settles` — CONFIRM 写入历史
2. `pickDecision_settles` — PICK_2 写入历史
3. `specifyDecision_settles` — SPECIFY 写入历史
4. `rejectDecision_notSettled` — REJECT 不写入
5. `noneDecision_notSettled` — NONE 不写入
6. `idempotent_sameJobResult` — 同任务同行重复审核覆盖

**HistoryInvalidatorTest 用例**：
1. `invalidateSingle` — 单条失效
2. `batchInvalidate` — 批量失效
3. `alreadyInvalid_noOp` — 已失效记录不二次更新

---

### Task 8：集成测试

**文件**：`test/.../enhance/Level0HistoryIntegrationTest.java`（新建）

**测试策略**：纯 JUnit + Mockito（mock Mapper），不依赖 Spring 上下文和数据库。

**端到端路径测试**：
1. **路径 A**：有 GRAY 行 + 客户物料编码命中 → candidate 写入 + result 升级为 **GREEN**
2. **路径 B**：有 GRAY 行 + 描述匹配命中 → candidate 写入 + result 升级为 **YELLOW**
3. **路径 C**：有 GRAY 行 + 无历史 → 保持 GRAY
4. **路径 D**：全部 GREEN → 跳过历史匹配
5. **沉淀→复用闭环**：先 settle 写入历史（含 descHash），再 match 验证可命中
6. **混合场景**：同一批 GRAY 行，部分 GREEN（料号命中），部分 YELLOW（描述命中），部分保持 GRAY

---

### Task 9：编译验证 + 全量测试 + 提交

- [ ] `mvn compile -pl customer-bom-server -am -q`
- [ ] `mvn test -pl customer-bom-server -Dtest=Level0HistoryMatcherTest,HistorySettlerTest,HistoryInvalidatorTest,Level0HistoryIntegrationTest`
- [ ] 运行已有 P1/P2 测试确保无回归
- [ ] git commit

---

## 四、文件变更清单

| 操作 | 文件 | 说明 |
|------|------|------|
| 新建 | `enhance/Level0HistoryMatcher.java` | 查历史 + 写候选 + 升级结果 |
| 新建 | `enhance/HistorySettler.java` | 审核后沉淀到 bom_match_history |
| 新建 | `enhance/HistoryInvalidator.java` | 历史失效（手动+批量） |
| 新建 | `pipeline/steps/HistoryDetStepHandler.java` | HISTORY_DET 编排步骤 |
| 新建 | `db/migration/V3__match_result_customer_fields.sql` | 结果表冗余客户字段 |
| 修改 | `pipeline/BomJobStateMachine.java` | TRANSITIONS + WORKER_STEP_HANDLERS |
| 修改 | `pipeline/steps/AssemblingStepHandler.java` | 出口改为 HISTORY_DET，convertRow 冗余字段 |
| 修改 | `domain/entity/BomMatchResultDO.java` | 新增 custMaterialNo/mpnA/description/wrapper |
| 新建 | `test/.../enhance/Level0HistoryMatcherTest.java` | 7 个用例 |
| 新建 | `test/.../enhance/HistorySettlerTest.java` | 6 个用例 |
| 新建 | `test/.../enhance/HistoryInvalidatorTest.java` | 3 个用例 |
| 新建 | `test/.../enhance/Level0HistoryIntegrationTest.java` | 4 个端到端路径 |

---

## 五、关键设计决策

### 5.1 匹配键设计（三级递降）

Level 0 历史匹配有三级匹配键，按精确程度递降：

| 级别 | 匹配键 | 精确程度 | 命中→风险等级 | 说明 |
|------|--------|---------|-------------|------|
| 1 | `customer_code` + `cust_material_no` | 精确 | **GREEN** | 同客户同物料编码 → 确定性极高 |
| 2 | `customer_code` + `mpn_norm` | 精确 | **GREEN** | 同客户同 MPN → 确定性高 |
| 3 | `customer_code` + `desc_hash` | **模糊** | **YELLOW** ⚠️ | 同客户、描述+封装文本一致 → 有参考价值但不确定 |

**第 3 级"描述匹配"设为 YELLOW 的理由**：
- 同一描述文字（如"电容 100nF 0402"）在不同项目中可能对应**不同品牌/精度/耐压**的物料
- 描述文本只是物料的部分特征，不是唯一标识
- 因此命中后标记为 YELLOW，审核工作簿中该行以黄色高亮展示，用户需明确确认或改选

**`desc_hash` 计算**：`SHA-1(normalize(description) + "|" + normalize(wrapper))`
- 归一化：小写、去首尾空白、去连续空格
- 拼接描述和封装后取 SHA-1，保证同一物料在不同格式下可匹配

P3 阶段 MPN 归一化功能未实现（P5），因此 `mpn_norm` 暂时存储原始 `mpnA` 值（小写去空白），
后续 P5 实现 MPN 归一化后替换。

### 5.2 `bom_match_result` 冗余字段

历史沉淀需要客户物料编码和 MPN。当前 `BomMatchResultDO` 只有 `extRowId`（匹配服务行 ID），
Agent 不直接访问匹配服务数据库。

**方案对比**：
| 方案 | 优点 | 缺点 |
|------|------|------|
| A. `bom_match_result` 冗余 4 字段 | 自包含，无远程调用 | 冗余存储 |
| B. 沉淀时回查 `getEarlyBomList` API | 不需要冗余字段 | 增加网络调用，EarlyBom 可能已被清理 |
| C. 新建 `bom_source_row` 表存原始行 | 完整数据 | 额外建表，P1 时已移除 |

**选择方案 A**：ASSEMBLING 阶段已经拉取了完整 EarlyBomRow，此时冗余 4 个字段成本极低（每行增加约 1KB），
且沉淀时完全自包含，不依赖外部服务。

### 5.3 重复沉淀策略

设计文档要求"同一任务可多次上传审核结果，以最后一次为准；历史沉淀按 `(job_id, result_id)` 覆盖"。

实现方式：沉淀前先按 `job_id` 删除旧记录，再重新插入。简单且满足幂等性要求。

### 5.4 `HISTORY_DET` 步骤位置

```
MATCHING_DET → ASSEMBLING → HISTORY_DET → REVIEW_READY
```

放在 ASSEMBLING 之后、REVIEW_READY 之前的原因：
- ASSEMBLING 完成后 `bom_match_result` 才有完整的 GRAY/GREEN 标记
- HISTORY_DET 命中后升级 GRAY→GREEN，审核工作簿中这些行变为绿色行
- 用户在 REVIEW_READY 看到的统计已包含历史匹配增益

---

## 六、风险与备注

| 风险 | 影响 | 缓解 |
|------|------|------|
| 历史数据初始为空，P3 首次运行无增益 | 功能正确但无效果 | 可选：从现有匹配结果导入种子历史 |
| MPN 归一化未实现，MPN 匹配精度低 | 仅 MPN 完全一致才命中 | P5 实现后自动提升 |
| 描述匹配可能误命中（同描述不同物料） | 推荐了错误料号 | YELLOW 风险等级 + 用户再确认机制 |
| `bom_match_result` 冗余字段增加存储 | 每任务约 KB 级别 | 可接受 |
| 历史失效依赖外部物料状态变更触发 | P3 只提供 API，不自动触发 | P6 对接物料变更事件 |
| 描述归一化粒度（大小写/空白/全半角） | 细微差异导致 desc_hash 不一致而漏匹配 | 归一化规则在 `computeDescHash` 中集中管理，后续可渐进增强 |

---

## 七、依赖

- **P1 编排 MVP**（✅ 已完成）：状态机、ASSEMBLING 步骤、bom_match_result 表
- **P2 AI 列映射**（✅ 已完成）：非直接依赖，但验证编排链路完整
- **P5 MPN 归一化**（未实现）：P3 暂用原始 MPN，P5 后增强
- **P6 审核工作簿**（未实现）：P3 的 HistorySettler 提供沉淀 API，P6 在审核完成时调用
