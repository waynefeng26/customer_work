# P6 审核与输出 — 实施计划

- **日期**：2026-12-01
- **前置**：P5 增强层（✅ `3b255665`）、Jev 物料分类（✅ `a1d53d36`）
- **设计来源**：实施规格 §1/§7 — 审核工作簿导出/回收 + 最终 BOM + 历史沉淀
- **状态**：📝 计划

---

## 一、背景与目标

### 1.1 什么是 P6

P1~P5 + Jev 建立了从上传→匹配→增强→风险分级的完整数据管道，管道终点是
`REVIEW_READY` 状态——所有行已有匹配结果和风险等级，但缺乏：

1. **审核工作簿导出**（`ReviewWorkbookExporter`）——将带风险标注的结果导出为 Excel，
   交业务人员审核确认/改选/指定料号/驳回。
2. **审核工作簿回收**（`ReviewWorkbookImporter`）——解析审核后回传的 Excel，
   校验有效性，逐行落库。
3. **审核处理**（`ReviewProcessingStepHandler`）——将审核决策写回 `bom_match_result`，
   触发历史沉淀和最终 BOM 生成。
4. **最终 BOM 导出**（`FinalBomExporter`）——生成符合匹配服务格式的最终 Excel，
   可选回写 Early BOM。
5. **结果回写**（`BomServiceClient.supplementResult`）——将 Agent 增强的 L0/L4 候选
   补充回现有匹配服务，实现闭环。

### 1.2 核心流程

```
  RISK_GRADING
      │
      ▼
  REVIEW_READY               ← 管道暂停，等待人工触发
      │  GET  /review-file   ← ① 导出审核工作簿 Excel
      │  POST /review        ← ② 上传审核结果 Excel
      ▼
  REVIEW_PROCESSING           ← Worker 自动推进
      │  ReviewProcessingStepHandler:
      │    a. 解析审核行 → bom_review_line
      │    b. 更新 bom_match_result.review_decision / final_material_code
      │    c. 历史沉淀 (HistorySettler.settle)
      │    d. 生成最终 BOM Excel → bom_file (FINAL_EXPORT)
      │    e. 可选：回写 supplementResult
      ▼
  COMPLETED
```

### 1.3 P6 范围

| 包含 | 不包含 |
|------|--------|
| `ReviewWorkbookExporter`：结果 → 审核 Excel 导出 | 前端审核 UI（本版纯 Excel 流转） |
| `ReviewWorkbookImporter`：审核 Excel → 逐行校验 → 落库 | 在线逐行审核 API |
| `ReviewProcessingStepHandler`：审核决策处理管道步骤 | 多轮审核/部分驳回重跑 |
| `FinalBomExporter`：最终 BOM Excel 生成 | 现有服务侧 Early BOM 自动写入 |
| `HistorySettler`：已实现（P5），P6 接入 | 审核权限精细控制（RBAC） |
| `BomServiceClient.supplementResult` 实现 | 客户导出模板定制化 |
| `ReviewController` 三个端点实现 | SSE 实时进度推送 |
| `REVIEW_PROCESSING` 步骤 + StepHandler 注册 | ADJUDICATING 步骤 |
| Flyway V7：`bom_match_result` 新增 `reviewer_comment` 列 | |
| 单元测试 + 集成测试 | |

---

## 二、现有代码分析

### 2.1 已有基础设施

| 组件 | 状态 | 文件 |
|------|------|------|
| `bom_review` 表 | ✅ V1 迁移已创建 | `V1__init_agent_core_tables.sql:142` |
| `bom_review_line` 表 | ✅ V1 迁移已创建 | `V1__init_agent_core_tables.sql:155` |
| `BomReviewDO` / `BomReviewLineDO` | ✅ Entity 已存在 | `domain/entity/` |
| `BomReviewMapper` / `BomReviewLineMapper` | ✅ Mapper 已存在 | `mapper/` |
| `BomJobDO.reviewFileId` / `finalFileId` | ✅ 字段已存在 | `domain/entity/BomJobDO.java:47-48` |
| `BomMatchResultDO.reviewDecision` / `finalMaterialCode` | ✅ 字段已存在 | `domain/entity/BomMatchResultDO.java:40-41` |
| `FilePurpose.REVIEW_EXPORT` / `FINAL_EXPORT` | ✅ 枚举已存在 | `domain/enums/FilePurpose.java` |
| `HistorySettler` | ✅ 已实现（P5）| `enhance/HistorySettler.java` |
| `ReviewController`（骨架） | ✅ 三个端点，均返回 "Not implemented" | `api/ReviewController.java` |
| `review/` 包 | ✅ 只有 `package-info.java` | `review/package-info.java` |
| `BomServiceClient.supplementResult` | 🟡 骨架，throw UnsupportedOperationException | `client/BomServiceClient.java:139` |
| `BomServiceClient.writeEarlyBom` | 🟡 骨架，throw UnsupportedOperationException | `client/BomServiceClient.java:142` |
| `AttachmentFileStorage` | ✅ starter 提供，MinIO 实现 | `customer-work-starter` |
| POI（Apache POI） | ✅ 已被 `ExcelConvertServiceImpl` 使用 | `convert/impl/` |
| 状态机 `REVIEW_READY → REVIEW_PROCESSING → COMPLETED` | ✅ 转换已合法 | `BomJobStateMachine.java:46-48` |

### 2.2 需要新建的组件

| 组件 | 包 | 说明 |
|------|-----|------|
| `ReviewWorkbookExporter` | `review/` | 结果行 → 审核 Excel（POI SXSSF） |
| `ReviewWorkbookImporter` | `review/` | 审核 Excel → 校验 → `BomReviewLineDO` 列表 |
| `FinalBomExporter` | `review/` | 审核后 → 最终 BOM Excel |
| `ReviewProcessingStepHandler` | `pipeline/steps/` | REVIEW_PROCESSING 管道步骤 |
| `ReviewService` | `service/` | 审核业务编排（Controller → Service → Exporter/Importer） |

### 2.3 需要修改的组件

| 组件 | 修改内容 |
|------|----------|
| `ReviewController` | 实现三个端点 |
| `BomServiceClient` | 实现 `supplementResult()` |
| `BomJobStateMachine` | WORKER_STEP_HANDLERS 添加 `REVIEW_PROCESSING` |
| `BomMatchResultDO` | 新增 `reviewerComment` 字段 |
| `LlmNode` | 新增 `EXPLAIN` 节点（生成风险说明文本） |
| `schema-h2.sql` | 添加 `reviewer_comment` 列 |

---

## 三、审核工作簿格式设计

### 3.1 导出 Excel 结构

> **设计原则**：一行一物料行（seq=1 的主料），每行包含客户信息、Agent 匹配结果、
> 风险等级、原因说明，以及审核操作列。替代料作为隐藏列或子行附带。

| 列 | 来源 | 说明 |
|----|------|------|
| A: 序号 | `seq` | 行号 |
| B: 客户物料编码 | `custMaterialNo` | |
| C: 描述/规格 | `description` | |
| D: 封装 | `wrapper` | |
| E: 客户 MPN | `mpnA` | |
| F: 推荐料号 | `materialCode` | Agent 推荐的 HET 物料编码 |
| G: 匹配来源 | `source` | L0_HIST / L123_MAPPING / L123_MPN / L4_PARAM |
| H: 匹配得分 | `score` | 0~100 |
| I: 风险等级 | `riskLevel` | GREEN / YELLOW / ORANGE / RED / GRAY |
| J: 风险说明 | `reasonText` | 人可读的原因说明 |
| K: 交叉校验 | `crossCheckStatus` | PASS / WARN / FAIL / SKIPPED |
| L: 候选料号2 | `altCandidates[0]` | 第二候选 |
| M: 候选料号3 | `altCandidates[1]` | 第三候选 |
| N: **审核决策** | ★ 审核人填写 | CONFIRM / PICK_2 / PICK_3 / SPECIFY / REJECT |
| O: **指定料号** | ★ 审核人填写 | 仅 SPECIFY 时填写 |
| P: **审核备注** | ★ 审核人填写 | 可选 |

**格式细节**：
- 表头行固定为第 1 行，数据从第 2 行开始
- 风险等级列使用条件格式着色（GREEN→绿底、YELLOW→黄底、ORANGE→橙底、RED→红底、GRAY→灰底）
- N 列使用下拉验证（CONFIRM / PICK_2 / PICK_3 / SPECIFY / REJECT）
- Sheet 名称固定为 `BOM Review`
- 隐藏列（Q~T）：`extRowId`、`resultId`、`jobUuid`、`version`（防篡改校验）

### 3.2 回收校验规则

| 校验项 | 规则 | 失败处理 |
|--------|------|----------|
| jobUuid 一致 | 隐藏列 jobUuid = 当前任务 | 整体拒绝 |
| version 一致 | 防止用旧版审核文件覆盖 | 整体拒绝 |
| extRowId 存在 | 每行的隐藏 extRowId 在 bom_match_result 中存在 | 跳过该行 |
| 决策值合法 | N 列值在 {CONFIRM, PICK_2, PICK_3, SPECIFY, REJECT, 空} 内 | 标记 invalid |
| SPECIFY 有料号 | 决策=SPECIFY 时 O 列非空 | 标记 invalid |
| PICK_2 有候选 | 决策=PICK_2 时 L 列非空 | 标记 invalid |
| PICK_3 有候选 | 决策=PICK_3 时 M 列非空 | 标记 invalid |

---

## 四、实施任务清单

### Task 1: Flyway V7 — bom_match_result 新增 reviewer_comment

**文件**：`src/main/resources/db/migration/V7__review_output.sql`

```sql
ALTER TABLE bom_match_result
    ADD COLUMN reviewer_comment TEXT DEFAULT NULL COMMENT '审核备注' AFTER final_material_code;
```

**同步修改**：
- `BomMatchResultDO` 新增 `reviewerComment` 字段
- `schema-h2.sql` 添加对应列

---

### Task 2: ReviewWorkbookExporter — 审核工作簿导出

**文件**：`src/main/java/com/richard/fyoung/bom/review/ReviewWorkbookExporter.java`

**职责**：
1. 查询 `bom_match_result`（指定 jobId、seq=1 的主料行）
2. 按风险等级排序（RED → ORANGE → YELLOW → GRAY → GREEN），高风险在前
3. 使用 POI `SXSSFWorkbook` 生成 Excel：
   - 写入表头（A~P 可见列 + Q~T 隐藏列）
   - 逐行写入数据
   - 设置风险等级条件格式
   - 设置审核决策下拉验证
   - 隐藏 Q~T 列
4. 返回 `byte[]`

**关键方法**：
```java
public byte[] export(Long jobId, String jobUuid) {
    List<BomMatchResultDO> results = loadResults(jobId);
    try (SXSSFWorkbook wb = new SXSSFWorkbook(100)) {
        Sheet sheet = wb.createSheet("BOM Review");
        writeHeader(sheet);
        writeDataRows(sheet, results, jobUuid);
        applyConditionalFormatting(sheet, results.size());
        applyValidation(sheet, results.size());
        hideColumns(sheet);
        return toBytes(wb);
    }
}
```

**依赖**：`BomMatchResultMapper`

---

### Task 3: ReviewWorkbookImporter — 审核工作簿回收

**文件**：`src/main/java/com/richard/fyoung/bom/review/ReviewWorkbookImporter.java`

**职责**：
1. 读取上传的 Excel（POI `XSSFWorkbook`）
2. 校验隐藏列的 `jobUuid`、`version`
3. 逐行解析审核决策：
   - 读取 N 列（决策）、O 列（指定料号）、P 列（备注）
   - 读取隐藏列 Q（extRowId）、R（resultId）
4. 执行校验规则（§3.2）
5. 返回 `ImportResult`（包含 `List<BomReviewLineDO>` + 校验摘要）

**关键方法**：
```java
public ImportResult importReview(InputStream excelStream, String expectedJobUuid) {
    try (Workbook wb = WorkbookFactory.create(excelStream)) {
        Sheet sheet = wb.getSheet("BOM Review");
        validateMeta(sheet, expectedJobUuid);
        return parseRows(sheet);
    }
}
```

**返回 DTO**：
```java
@Data
public class ImportResult {
    private boolean valid;              // 整体是否通过
    private String rejectReason;        // 整体拒绝原因（jobUuid/version 不匹配）
    private List<BomReviewLineDO> lines; // 有效行
    private int totalRows;
    private int validRows;
    private int invalidRows;
    private int skippedRows;            // 决策为空的行
    private List<String> warnings;      // 校验警告
}
```

---

### Task 4: ReviewService — 审核业务编排

**文件**：`src/main/java/com/richard/fyoung/bom/service/ReviewService.java`

**职责**：协调 Controller → Exporter/Importer → 存储 → 状态机

**方法**：

```java
// 1. 导出审核工作簿
public byte[] exportReviewFile(String jobUuid) {
    BomJobDO job = findJobByUuid(jobUuid);
    assertStatus(job, "REVIEW_READY", "REVIEW_PROCESSING", "COMPLETED");
    byte[] excel = exporter.export(job.getId(), job.getJobUuid());
    // 存储到 MinIO 并记录 bom_file
    BomFileDO file = saveFile(excel, job, FilePurpose.REVIEW_EXPORT, "review.xlsx");
    job.setReviewFileId(file.getId());
    jobMapper.updateById(job);
    return excel;
}

// 2. 上传审核结果
public Map<String, Object> uploadReview(String jobUuid, MultipartFile file, String reviewerId) {
    BomJobDO job = findJobByUuid(jobUuid);
    assertStatus(job, "REVIEW_READY");
    // 保存上传文件
    BomFileDO uploadFile = saveMultipartFile(file, job, FilePurpose.REVIEW_UPLOAD);
    // 解析 + 校验
    ImportResult result = importer.importReview(file.getInputStream(), jobUuid);
    if (!result.isValid()) return Map.of("success", false, "reason", result.getRejectReason());
    // 写入 bom_review + bom_review_line
    BomReviewDO review = createReview(job, uploadFile, reviewerId, result);
    // 推进状态机：REVIEW_READY → REVIEW_PROCESSING
    stateMachine.transition(job.getId(), "REVIEW_PROCESSING");
    taskQueue.enqueue(job.getId(), "STEP", "REVIEW_PROCESSING", "{}");
    return Map.of("success", true, "reviewId", review.getId(), ...result.summary());
}

// 3. 下载最终 BOM
public byte[] downloadFinalFile(String jobUuid) {
    BomJobDO job = findJobByUuid(jobUuid);
    assertStatus(job, "COMPLETED");
    BomFileDO file = fileMapper.selectById(job.getFinalFileId());
    return attachmentStorage.read(file.getStoragePath());
}
```

**依赖**：`ReviewWorkbookExporter`、`ReviewWorkbookImporter`、`AttachmentFileStorage`、
`BomJobStateMachine`、`BomTaskQueue`、各 Mapper

---

### Task 5: ReviewProcessingStepHandler — 审核处理管道步骤

**文件**：`src/main/java/com/richard/fyoung/bom/pipeline/steps/ReviewProcessingStepHandler.java`

**执行流程**：

```
1. 加载最新的 bom_review（status=PROCESSING） + bom_review_line
2. 更新 bom_match_result:
   - review_decision = line.decision
   - final_material_code = 确定最终料号
   - reviewer_comment = line.comment
3. 调用 HistorySettler.settle(job, review, lines)
4. 生成最终 BOM Excel → 保存到 MinIO → bom_file (FINAL_EXPORT)
5. 更新 bom_job: final_file_id, review 的 status → ACCEPTED
6. 可选：回写 supplementResult（如果有 L0/L4 增强的候选）
7. 返回 StepResult.success("COMPLETED")
```

**关键方法**：
```java
@Component("reviewProcessingStepHandler")
public class ReviewProcessingStepHandler implements StepHandler {

    @Override
    public StepResult execute(BomJobDO job) {
        BomReviewDO review = loadLatestReview(job.getId());
        List<BomReviewLineDO> lines = loadReviewLines(review.getId());

        // 1. 更新结果行
        applyDecisions(job, lines);

        // 2. 历史沉淀
        int settled = historySettler.settle(job, review, lines);

        // 3. 生成最终 BOM
        byte[] finalExcel = finalBomExporter.export(job);
        BomFileDO finalFile = saveFile(finalExcel, job, FilePurpose.FINAL_EXPORT);
        job.setFinalFileId(finalFile.getId());

        // 4. 更新审核状态
        review.setStatus("ACCEPTED");
        review.setSummary(buildSummary(lines, settled));
        reviewMapper.updateById(review);
        jobMapper.updateById(job);

        return StepResult.success("COMPLETED");
    }
}
```

**注册**：`BomJobStateMachine.WORKER_STEP_HANDLERS` 添加 `"REVIEW_PROCESSING" → "reviewProcessingStepHandler"`

---

### Task 6: FinalBomExporter — 最终 BOM 导出

**文件**：`src/main/java/com/richard/fyoung/bom/review/FinalBomExporter.java`

**职责**：
1. 查询已审核完的 `bom_match_result`（`review_decision IS NOT NULL`）
2. 按客户行序号排列
3. 生成标准格式 Excel：

| 列 | 说明 |
|----|------|
| 客户物料编码 | `custMaterialNo` |
| 描述/规格 | `description` |
| 封装 | `wrapper` |
| 客户 MPN | `mpnA` |
| HET 物料编码 | `finalMaterialCode` |
| 匹配来源 | `source` |
| 审核决策 | `reviewDecision` |
| 风险等级 | `riskLevel` |
| 匹配得分 | `score` |
| 审核备注 | `reviewerComment` |

4. REJECT 行单独标红，不填料号
5. 返回 `byte[]`

---

### Task 7: BomServiceClient.supplementResult 实现

**文件**：`src/main/java/com/richard/fyoung/bom/client/BomServiceClient.java`

**实现**：
```java
public Map<String, Object> supplementResult(String bomId, SupplementRequest request) {
    try {
        ResponseEntity<Map> response = restTemplate.exchange(
            "/bom/bmHetEarlyBom/supplement?bomId=" + bomId,
            HttpMethod.POST, new HttpEntity<>(request), Map.class);
        return response.getBody();
    } catch (HttpClientErrorException | HttpServerErrorException e) {
        throw new BomServiceException("supplementResult failed", e.getStatusCode().value(),
            e.getResponseBodyAsString());
    }
}
```

> **注意**：现有匹配服务是否支持 supplement API 需确认。如不支持，此步骤标记为
> 可选（`BomProperties.enableSupplementWriteback`），默认 false。

---

### Task 8: ReviewController 端点实现

**文件**：`src/main/java/com/richard/fyoung/bom/api/ReviewController.java`

```java
@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;

    @GetMapping("/review-file")
    public ResponseEntity<byte[]> downloadReviewFile(@PathVariable String jobUuid) {
        byte[] excel = reviewService.exportReviewFile(jobUuid);
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=review_" + jobUuid + ".xlsx")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(excel);
    }

    @SaCheckPermission("bom:review")
    @PostMapping("/review")
    public BomResponse<Map<String, Object>> uploadReview(
            @PathVariable String jobUuid,
            @RequestParam("file") MultipartFile file) {
        String reviewerId = StpUtil.getLoginIdAsString();
        Map<String, Object> result = reviewService.uploadReview(jobUuid, file, reviewerId);
        return BomResponse.ok(result);
    }

    @GetMapping("/final-file")
    public ResponseEntity<byte[]> downloadFinalFile(@PathVariable String jobUuid) {
        byte[] excel = reviewService.downloadFinalFile(jobUuid);
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=final_" + jobUuid + ".xlsx")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(excel);
    }
}
```

---

### Task 9: 状态机注册 + Worker 路由

**修改**：`BomJobStateMachine.java`

```java
// WORKER_STEP_HANDLERS 添加：
Map.entry("REVIEW_PROCESSING", "reviewProcessingStepHandler")
```

---

### Task 10: 单元测试（20+ cases）

| 测试类 | 覆盖范围 | 预估 cases |
|--------|----------|-----------|
| `ReviewWorkbookExporterTest` | 导出格式、排序、条件格式、隐藏列 | 5 |
| `ReviewWorkbookImporterTest` | 合法解析、jobUuid 校验、决策校验、SPECIFY 校验 | 8 |
| `FinalBomExporterTest` | 最终 BOM 格式、REJECT 行处理 | 3 |
| `ReviewServiceTest` | 状态校验、文件保存、状态机推进 | 4 |
| `ReviewProcessingStepHandlerTest` | 决策写回、历史沉淀调用、最终文件生成 | 4 |

---

### Task 11: 集成测试（8+ cases）

| 测试类 | 覆盖范围 |
|--------|----------|
| `ReviewOutputIntegrationTest` | 状态机路径完整性、端到端流程校验、导出→导入一致性 |

用例：
1. 状态机 `REVIEW_READY → REVIEW_PROCESSING → COMPLETED` 合法
2. 状态机 `COMPLETED → REVIEW_PROCESSING` 合法（重新审核）
3. 审核决策枚举完整性
4. 导出 Excel → 填审核 → 导入 → 校验通过（roundtrip）
5. 隐藏列 jobUuid 篡改 → 整体拒绝
6. SPECIFY 无料号 → 行标记 invalid
7. PICK_2 无候选 → 行标记 invalid
8. FinalBomExporter 输出列完整性

---

### Task 12: 编译 + 全量测试 + 提交

```
mvn clean test -pl customer-bom-server -Dtest='!MysqlCompatibilityTest'
git add -A && git commit
```

---

## 五、实施顺序与依赖

```
Task 1 (V7 DDL)
    ↓
Task 2 (Exporter)  ──┐
Task 3 (Importer)  ──┤── 无依赖，可并行
Task 6 (FinalBom)  ──┤
Task 7 (Supplement)──┘
    ↓
Task 4 (ReviewService)      ← 依赖 T2 + T3
Task 5 (StepHandler)        ← 依赖 T4 + T6
Task 8 (Controller)         ← 依赖 T4
Task 9 (状态机注册)          ← 依赖 T5
    ↓
Task 10 (单元测试)
Task 11 (集成测试)
    ↓
Task 12 (编译 + 提交)
```

---

## 六、风险与决策

### 6.1 现有服务 supplement API

现有匹配服务是否支持 `supplementResult` 回写仍待确认。处理方案：

| 场景 | 处理 |
|------|------|
| 有 supplement API | Task 7 正常实现 |
| 无 supplement API | `BomProperties.enableSupplementWriteback=false`（默认），Task 7 实现为 no-op |
| 后续开放 API | 配置开关打开即可 |

### 6.2 审核 Excel 版本防冲突

设计通过隐藏列 `version`（审核文件生成时间戳）防止用旧版审核文件覆盖新数据。
校验时比较 `version >= review_file 生成时间`。

### 6.3 大文件性能

- 导出使用 `SXSSFWorkbook`（流式写入，100 行窗口），5000 行不会 OOM
- 导入使用 `XSSFWorkbook`（DOM 模式），5000 行约 50MB 内存，可接受
- 超过 10000 行考虑切换 SAX 解析（本版不做）

### 6.4 审核工作簿字段与 EarlyBomRow 的映射

导出时 `bom_match_result` 的字段（`description`、`wrapper`、`mpnA` 等）已在 P3
ASSEMBLING 阶段从 `EarlyBomRow` 冗余填充，P6 直接使用这些冗余字段，无需再查外部服务。

---

## 七、文件清单

### 新建文件

| # | 文件 | 说明 |
|---|------|------|
| 1 | `src/main/resources/db/migration/V7__review_output.sql` | DDL |
| 2 | `src/main/java/.../review/ReviewWorkbookExporter.java` | 审核 Excel 导出 |
| 3 | `src/main/java/.../review/ReviewWorkbookImporter.java` | 审核 Excel 解析 |
| 4 | `src/main/java/.../review/ImportResult.java` | 导入结果 DTO |
| 5 | `src/main/java/.../review/FinalBomExporter.java` | 最终 BOM 导出 |
| 6 | `src/main/java/.../service/ReviewService.java` | 审核业务编排 |
| 7 | `src/main/java/.../pipeline/steps/ReviewProcessingStepHandler.java` | 管道步骤 |
| 8 | `src/test/java/.../review/ReviewWorkbookExporterTest.java` | |
| 9 | `src/test/java/.../review/ReviewWorkbookImporterTest.java` | |
| 10 | `src/test/java/.../review/FinalBomExporterTest.java` | |
| 11 | `src/test/java/.../service/ReviewServiceTest.java` | |
| 12 | `src/test/java/.../pipeline/steps/ReviewProcessingStepHandlerTest.java` | |
| 13 | `src/test/java/.../integration/ReviewOutputIntegrationTest.java` | |

### 修改文件

| # | 文件 | 修改内容 |
|---|------|----------|
| 1 | `domain/entity/BomMatchResultDO.java` | 新增 `reviewerComment` |
| 2 | `api/ReviewController.java` | 实现三个端点 |
| 3 | `client/BomServiceClient.java` | 实现 `supplementResult()` |
| 4 | `pipeline/BomJobStateMachine.java` | WORKER_STEP_HANDLERS 添加 REVIEW_PROCESSING |
| 5 | `domain/enums/LlmNode.java` | 新增 `EXPLAIN` |
| 6 | `src/test/resources/schema-h2.sql` | reviewer_comment 列 |
| 7 | `BomAgentApplicationTest.java` | 更新 mapper/bean 计数（如有变化） |
| 8 | `EntityDdlConsistencyTest.java` | 添加 V7 ALTER TABLE 解析 |
