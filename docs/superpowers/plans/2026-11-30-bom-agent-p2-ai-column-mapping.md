# BOM 转换 Agent P2 AI 列映射 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现 `ExcelConvertService` 的完整功能——Excel 解析（POI 读取 + 表头识别）、列映射三条路径（A: 标准模板精确匹配 / B: 客户模板历史复用 / C: LLM AI 推断）、标准格式 Excel 生成。P2 完成后，系统可以处理**任意格式**的客户 BOM Excel，不再需要用户手动调整文件格式。

**Architecture:** `convert/` 包（格式转换层）+ `llm/` 包（LLM 网关 + 列映射节点）。`ExcelConvertServiceImpl` 编排三条映射路径，优先确定性匹配（路径 A/B），未命中时经 `ColumnMappingNode` 调用 LLM 推断（路径 C）。LLM 调用记录写入 `bom_llm_call` 表。模型构建复用 starter `ChatModelFactory`。

**Tech Stack:** Java 17, Spring Boot 3.2.5, Apache POI 5.5.1 (SXSSFWorkbook), AgentScope Model API (via starter `ChatModelFactory`), MyBatis-Plus, MySQL 8.0, H2 (测试)

**Dependencies:**
- P1 编排 MVP 全部完成（状态机 + 任务队列 + Worker + BomServiceClient + MinIO 对接）
- P0 骨架就绪（Entity/Mapper/DDL 对 `bom_column_profile` 和 `bom_llm_call` 表已创建）
- `customer-work-starter` 依赖已配置（提供 `ChatModelFactory`、`ModelProperties`）

## Global Constraints

- 包名 `com.richard.fyoung.bom`
- P2 只实现列映射相关能力，不涉及匹配增强（Level 0/4）和审核工作簿
- 标准模板目标列（30 列，对齐 `BmHetBomImportDto`）：客户物料编码、客户物料名称、描述/规格、封装、位号、数量、单位、物料等级、板别、强制匹配AML、制造商名称1~10、制造商物料编码1~10
- LLM 温度 = 0（确定性输出），JSON Schema 结构化输出，服务端校验
- LLM 节点失败不阻塞任务：标记为待用户手动映射，退化到路径 B 的用户确认流程
- 列映射三条路径（详设 §7.2）：
  - **路径 A**（标准模板精确匹配）：表头与 30 列标准标题精确匹配（忽略大小写和空白）→ 确定性，不调 LLM
  - **路径 B**（客户模板复用）：计算表头签名 SHA-1 → 查 `bom_column_profile` → 命中则复用（同客户同签名 → 直接采用；重合率 ≥ 80% → 参考）
  - **路径 C**（LLM 推断）：路径 A/B 未命中 → 调用 `ColumnMappingNode` → 结构化 JSON 输出 → 服务端校验
- LLM 调用计量：每次调用写 `bom_llm_call`（node=COLUMN_MAPPING, 含 token 数、延迟、状态）
- 路径 A 和完全命中的路径 B 仍进入 `MAPPING_PENDING` 由用户确认（除非 `autoConfirm=true`），但预填全部映射
- POI 操作使用 `SXSSFWorkbook`（流式写入）避免大文件 OOM
- Prompt 模板文件 `resources/prompts/column_mapping/v1.md`，支持版本化

## P2 数据流（格式转换层视角）

```
客户原始 Excel
  │
  ▼
parseHeaders(InputStream, fileName)
  │  → POI 读取 sheet 列表
  │  → 识别候选表头行（评分：非空率 + 文本密度 + 无数字行优先）
  │  → 提取前 N 行预览数据
  │  → 返回 ExcelParseResult
  │
  ▼
inferColumnMapping(customerCode, parseResult)
  │
  ├─ 路径 A: 标准模板精确匹配 ← StandardTemplateFields.match()
  │          表头与标准 30 列标题精确匹配 → ColumnMappingResult(PROFILE, confidence=1.0)
  │
  ├─ 路径 B: 客户模板复用 ← BomColumnProfileMapper 查询
  │          SHA-1 签名匹配 → ColumnMappingResult(PROFILE, confidence=0.95)
  │          重合率 ≥ 80% → 作为参考交给路径 C
  │
  └─ 路径 C: LLM 推断 ← ColumnMappingNode.infer()
             构造 prompt → ChatModelFactory 调用 → 结构化输出 → 校验
             → ColumnMappingResult(AI, confidence=LLM输出)
  │
  ▼
（用户确认 → MappingService.confirmMapping()）
  │
  ▼
convert(InputStream, fileName, confirmedMapping)
  │  → POI 读取源数据（从 dataStartRow 开始）
  │  → 按 mapping 重映射列
  │  → SXSSFWorkbook 写入标准模板格式
  │  → 返回 byte[]
```

---

### Task 1: 标准模板字段定义与精确匹配（路径 A）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/StandardTemplateFields.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/convert/StandardTemplateFieldsTest.java`

**Interfaces:**
- Consumes: 详设 §3.1 标准字段定义、§7.2 路径 A 规则
- Produces: `StandardTemplateFields` — 标准列头常量 + 精确匹配方法

- [ ] **Step 1: 创建 StandardTemplateFields 常量类**

定义标准模板的 30 列字段（对齐 `BmHetBomImportDto` 和 `BmCustomerTemplateDatafield`）。

```java
package com.richard.fyoung.bom.convert;

import java.util.*;

/**
 * 标准 BOM 模板字段定义（30 列）。
 * <p>对齐现有匹配服务的 OEMBOM 导入模板，作为列映射的目标字段集合。</p>
 */
public final class StandardTemplateFields {

    private StandardTemplateFields() {}

    /** 标准字段名 → 模板列标题 */
    public static final Map<String, String> FIELD_TO_LABEL;

    /** 模板列标题（小写去空白）→ 标准字段名，用于精确匹配 */
    public static final Map<String, String> LABEL_TO_FIELD;

    /** 标准列标题的有序列表（写 Excel 时的列顺序） */
    public static final List<String> ORDERED_LABELS;

    static {
        Map<String, String> f2l = new LinkedHashMap<>();
        f2l.put("cust_material_no",   "客户物料编码");
        f2l.put("cust_material_name", "客户物料名称");
        f2l.put("description",        "描述/规格");
        f2l.put("wrapper",            "封装");
        f2l.put("tag_num",            "位号");
        f2l.put("num",                "数量");
        f2l.put("unit",               "单位");
        f2l.put("material_rank",      "物料等级");
        f2l.put("board_type",         "板别");
        f2l.put("match_aml",          "强制匹配AML");
        for (int i = 1; i <= 10; i++) {
            f2l.put("mfr_name_" + i, "制造商名称" + i);
            f2l.put("mpn_" + i,      "制造商物料编码" + i);
        }
        FIELD_TO_LABEL = Collections.unmodifiableMap(f2l);
        ORDERED_LABELS = List.copyOf(f2l.values());

        Map<String, String> l2f = new LinkedHashMap<>();
        f2l.forEach((field, label) -> l2f.put(normalize(label), field));
        LABEL_TO_FIELD = Collections.unmodifiableMap(l2f);
    }

    /**
     * 路径 A：标准模板精确匹配。
     * <p>将客户 Excel 的列头与标准 30 列标题逐一比对（忽略大小写和首尾空白）。
     * 匹配列数 ≥ 必填字段数（至少 3 列：编码/描述/MPN 之一 + 任意 2 列）时视为命中。</p>
     *
     * @param customerHeaders 客户 Excel 的列头列表
     * @return 匹配结果（null 表示未命中）
     */
    public static ColumnMappingResult matchStandardTemplate(List<String> customerHeaders) {
        if (customerHeaders == null || customerHeaders.isEmpty()) return null;

        Map<String, String> mapping = new LinkedHashMap<>();
        int matchCount = 0;
        for (String header : customerHeaders) {
            String field = LABEL_TO_FIELD.get(normalize(header));
            if (field != null) {
                mapping.put(field, header);
                matchCount++;
            }
        }

        // 至少匹配到 5 列标准字段才算命中
        if (matchCount < 5) return null;

        ColumnMappingResult result = new ColumnMappingResult();
        result.setSource(ColumnMappingResult.MappingSource.PROFILE);
        result.setMapping(mapping);
        result.setConfidence(1.0);
        result.setHeaderSignature(computeSignature(customerHeaders));

        // 记录未映射的列
        List<String> unmapped = new ArrayList<>();
        for (String header : customerHeaders) {
            if (header != null && !header.isBlank()
                    && LABEL_TO_FIELD.get(normalize(header)) == null) {
                unmapped.add(header);
            }
        }
        result.setUnmappedColumns(unmapped);
        return result;
    }

    /**
     * 计算列头签名：各单元格小写、去空白后用 | 连接取 SHA-1。
     */
    public static String computeSignature(List<String> headers) {
        String joined = headers.stream()
            .map(StandardTemplateFields::normalize)
            .reduce((a, b) -> a + "|" + b)
            .orElse("");
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest(joined.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 标准化：小写 + 去首尾空白 */
    static String normalize(String s) {
        return s == null ? "" : s.strip().toLowerCase();
    }
}
```

- [ ] **Step 2: 单测——标准模板精确匹配**

```java
package com.richard.fyoung.bom.convert;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StandardTemplateFieldsTest {

    @Test
    void matchStandardTemplate_fullMatch() {
        // 完整 30 列标准模板
        List<String> headers = new ArrayList<>(StandardTemplateFields.ORDERED_LABELS);
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNotNull(result);
        assertEquals(ColumnMappingResult.MappingSource.PROFILE, result.getSource());
        assertEquals(1.0, result.getConfidence());
        assertEquals(30, result.getMapping().size());
        assertTrue(result.getUnmappedColumns().isEmpty());
    }

    @Test
    void matchStandardTemplate_caseInsensitive() {
        List<String> headers = List.of("客户物料编码", " 描述/规格 ", "封装", "位号", "数量",
            "单位", "制造商名称1", "制造商物料编码1");
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNotNull(result);
        assertTrue(result.getMapping().containsKey("description"));
    }

    @Test
    void matchStandardTemplate_tooFewMatches_returnsNull() {
        List<String> headers = List.of("Part Number", "Qty", "Description");
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNull(result, "英文列头不应命中标准中文模板");
    }

    @Test
    void matchStandardTemplate_withExtraColumns() {
        List<String> headers = new ArrayList<>(StandardTemplateFields.ORDERED_LABELS);
        headers.add("备注");
        headers.add("客户项目编号");
        ColumnMappingResult result = StandardTemplateFields.matchStandardTemplate(headers);
        assertNotNull(result);
        assertEquals(2, result.getUnmappedColumns().size());
        assertTrue(result.getUnmappedColumns().contains("备注"));
    }

    @Test
    void computeSignature_deterministic() {
        List<String> h1 = List.of("Part Number", "Description", "Qty");
        List<String> h2 = List.of("Part Number", "Description", "Qty");
        assertEquals(
            StandardTemplateFields.computeSignature(h1),
            StandardTemplateFields.computeSignature(h2));
    }

    @Test
    void computeSignature_caseInsensitive() {
        List<String> h1 = List.of("Part Number", "Description");
        List<String> h2 = List.of("part number", "description");
        assertEquals(
            StandardTemplateFields.computeSignature(h1),
            StandardTemplateFields.computeSignature(h2));
    }

    @Test
    void orderedLabels_has30columns() {
        assertEquals(30, StandardTemplateFields.ORDERED_LABELS.size());
    }
}
```

---

### Task 2: Excel 解析——parseHeaders 实现

**Files:**
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/impl/ExcelConvertServiceImpl.java`
- Create: `customer-bom-server/src/test/java/com/richard/fyoung/bom/convert/impl/ExcelConvertServiceImplTest.java`
- Create: `customer-bom-server/src/test/resources/testdata/sample_bom_standard.xlsx`
- Create: `customer-bom-server/src/test/resources/testdata/sample_bom_custom.xlsx`

**Interfaces:**
- Consumes: Apache POI (`poi-ooxml` 已在 pom.xml), `ExcelConvertService` 接口
- Produces: `parseHeaders()` 实现 — 能解析任意客户 Excel，输出 sheet 信息 + 候选表头行 + 预览数据

- [ ] **Step 1: 实现 parseHeaders()**

```java
// ExcelConvertServiceImpl 中

@Override
public ExcelParseResult parseHeaders(InputStream fileInputStream, String fileName) {
    try (Workbook workbook = WorkbookFactory.create(fileInputStream)) {
        ExcelParseResult result = new ExcelParseResult();

        // 1. 收集 sheet 信息
        List<ExcelParseResult.SheetInfo> sheets = new ArrayList<>();
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            Sheet sheet = workbook.getSheetAt(i);
            ExcelParseResult.SheetInfo info = new ExcelParseResult.SheetInfo();
            info.setIndex(i);
            info.setName(sheet.getSheetName());
            info.setRowCount(sheet.getLastRowNum() + 1);
            sheets.add(info);
        }
        result.setSheets(sheets);

        // 2. 在第一个有数据的 sheet 上识别候选表头行
        Sheet mainSheet = findMainSheet(workbook);
        if (mainSheet == null) {
            result.setHeaderCandidates(List.of());
            result.setPreviewRows(List.of());
            return result;
        }

        result.setHeaderCandidates(detectHeaderCandidates(mainSheet));

        // 3. 提取预览数据（表头候选行起的前 12 行）
        result.setPreviewRows(extractPreviewRows(mainSheet, result.getHeaderCandidates()));

        return result;
    } catch (Exception e) {
        throw new RuntimeException("Excel 解析失败: " + e.getMessage(), e);
    }
}
```

**关键辅助方法**：

```java
/**
 * 找主 sheet：优先名称含 "bom" 的 sheet，否则取第一个非空 sheet。
 */
private Sheet findMainSheet(Workbook workbook) { ... }

/**
 * 候选表头识别算法：
 * - 遍历前 20 行
 * - 对每行评分：非空单元格比例 × 文本单元格比例 × (1 - 数字单元格比例)
 * - 评分 > 阈值的行作为候选，按评分降序
 */
private List<ExcelParseResult.HeaderCandidate> detectHeaderCandidates(Sheet sheet) { ... }

/**
 * 读取指定行的所有单元格文本值。
 */
private List<String> readRowAsStrings(Row row) { ... }

/**
 * 提取预览数据行。
 */
private List<Map<String, String>> extractPreviewRows(
    Sheet sheet, List<ExcelParseResult.HeaderCandidate> candidates) { ... }
```

- [ ] **Step 2: 创建测试用 Excel 文件**

用 POI 在 `@BeforeAll` 中动态生成测试 Excel：
1. `sample_bom_standard.xlsx`：使用标准 30 列标题 + 10 行数据
2. `sample_bom_custom.xlsx`：使用英文列头（Part No, Description, Qty, Reference, Mfr, Mfr P/N）+ 表头在第 4 行 + 前 3 行为公司信息

- [ ] **Step 3: parseHeaders 单测**

```java
@Test
void parseHeaders_standardTemplate() {
    // 标准模板 Excel → 应识别出表头在第 1 行，30 列
    ExcelParseResult result = service.parseHeaders(standardStream, "standard.xlsx");
    assertFalse(result.getSheets().isEmpty());
    assertFalse(result.getHeaderCandidates().isEmpty());
    assertEquals(30, result.getHeaderCandidates().get(0).getColumns().size());
}

@Test
void parseHeaders_customTemplate_headerNotOnRow1() {
    // 表头在第 4 行的客户 Excel → 应识别出表头在第 3 行（0-based）
    ExcelParseResult result = service.parseHeaders(customStream, "custom.xlsx");
    var best = result.getHeaderCandidates().stream()
        .max(Comparator.comparingDouble(c -> c.getConfidence()))
        .orElse(null);
    assertNotNull(best);
    assertEquals(3, best.getHeaderRow()); // 0-based 第 4 行
}

@Test
void parseHeaders_emptyFile() {
    // 空 Excel → 不应抛异常
    ExcelParseResult result = service.parseHeaders(emptyStream, "empty.xlsx");
    assertTrue(result.getHeaderCandidates().isEmpty());
}
```

---

### Task 3: 客户模板历史复用（路径 B）

**Files:**
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/impl/ExcelConvertServiceImpl.java`
- Create: `customer-bom-server/src/test/java/com/richard/fyoung/bom/convert/impl/ColumnMappingProfileTest.java`

**Interfaces:**
- Consumes: `BomColumnProfileMapper` (P0), `StandardTemplateFields.computeSignature()`
- Produces: `inferColumnMapping()` 中路径 A + B 的确定性逻辑

- [ ] **Step 1: 注入依赖并实现 inferColumnMapping() 确定性路径**

```java
// ExcelConvertServiceImpl 注入

private final BomColumnProfileMapper profileMapper;
private final ObjectMapper objectMapper;

@Override
public ColumnMappingResult inferColumnMapping(String customerCode, ExcelParseResult parseResult) {
    if (parseResult.getHeaderCandidates().isEmpty()) {
        return emptyResult(parseResult);
    }

    // 选择最优候选表头
    ExcelParseResult.HeaderCandidate best = parseResult.getHeaderCandidates().stream()
        .max(Comparator.comparingDouble(ExcelParseResult.HeaderCandidate::getConfidence))
        .orElse(parseResult.getHeaderCandidates().get(0));

    List<String> headers = best.getColumns();

    // 路径 A: 标准模板精确匹配
    ColumnMappingResult standardMatch = StandardTemplateFields.matchStandardTemplate(headers);
    if (standardMatch != null) {
        standardMatch.setHeaderRow(best.getHeaderRow());
        standardMatch.setSheetIndex(best.getSheetIndex());
        log.info("路径 A 命中：标准模板精确匹配，匹配 {} 列", standardMatch.getMapping().size());
        return standardMatch;
    }

    // 路径 B: 客户模板复用
    String signature = StandardTemplateFields.computeSignature(headers);
    ColumnMappingResult profileMatch = matchFromProfile(customerCode, signature, headers);
    if (profileMatch != null) {
        profileMatch.setHeaderRow(best.getHeaderRow());
        profileMatch.setSheetIndex(best.getSheetIndex());
        profileMatch.setHeaderSignature(signature);
        return profileMatch;
    }

    // 路径 C: LLM 推断（Task 5 实现）
    return invokeLlmMapping(customerCode, parseResult, best, signature);
}
```

- [ ] **Step 2: 实现 matchFromProfile() 客户模板查询**

```java
/**
 * 路径 B: 在 bom_column_profile 中查找匹配的客户模板。
 * <p>匹配规则（详设 §7.2）：
 * 1. 同客户同签名 → 直接采用（confidence=0.95）
 * 2. 同客户签名不同但表头重合率 ≥ 80% → 作为参考（返回 null，由路径 C 使用参考模板）
 * 3. 同集团客户的模板作为参考</p>
 */
private ColumnMappingResult matchFromProfile(
        String customerCode, String signature, List<String> headers) {
    // 1. 精确匹配：同客户 + 同签名
    BomColumnProfileDO exactMatch = profileMapper.selectOne(
        new LambdaQueryWrapper<BomColumnProfileDO>()
            .eq(BomColumnProfileDO::getCustomerCode, customerCode)
            .eq(BomColumnProfileDO::getHeaderSignature, signature)
            .last("LIMIT 1"));

    if (exactMatch != null) {
        log.info("路径 B 命中：客户模板精确匹配，profileId={}", exactMatch.getId());
        return buildFromProfile(exactMatch, 0.95);
    }

    // 2. 模糊匹配：同客户的其他模板，计算重合率
    List<BomColumnProfileDO> customerProfiles = profileMapper.selectList(
        new LambdaQueryWrapper<BomColumnProfileDO>()
            .eq(BomColumnProfileDO::getCustomerCode, customerCode)
            .orderByDesc(BomColumnProfileDO::getUpdatedAt)
            .last("LIMIT 5"));

    for (BomColumnProfileDO profile : customerProfiles) {
        double overlap = computeOverlap(headers, profile);
        if (overlap >= 0.8) {
            log.info("路径 B 部分命中：重合率 {}, 作为参考传给 LLM", overlap);
            // 重合率高但签名不同，不直接采用；存储为参考供路径 C 使用
            break;
        }
    }

    return null; // 未命中，进入路径 C
}
```

- [ ] **Step 3: 客户模板匹配单测（H2 数据库）**

```java
@SpringBootTest
@ActiveProfiles("test")
class ColumnMappingProfileTest {

    @Autowired BomColumnProfileMapper profileMapper;
    @Autowired ExcelConvertService convertService;

    @BeforeEach
    void setUp() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void inferColumnMapping_pathB_exactSignatureMatch() {
        // 预插入一条 profile，签名与测试 Excel 表头一致
        BomColumnProfileDO profile = new BomColumnProfileDO();
        profile.setCustomerCode("CUST001");
        profile.setHeaderSignature(StandardTemplateFields.computeSignature(
            List.of("Part No", "Description", "Qty", "Reference")));
        profile.setMapping("{\"cust_material_no\":\"Part No\",\"description\":\"Description\"}");
        // ... 插入

        ExcelParseResult parseResult = buildMockParseResult(
            List.of("Part No", "Description", "Qty", "Reference"));

        ColumnMappingResult result = convertService.inferColumnMapping("CUST001", parseResult);
        assertEquals(ColumnMappingResult.MappingSource.PROFILE, result.getSource());
        assertEquals(0.95, result.getConfidence(), 0.01);
    }
}
```

---

### Task 4: LLM 网关——BomModelGateway

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/llm/BomModelGateway.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomLlmProperties.java`
- Modify: `customer-bom-server/src/main/resources/application.yml` — 添加 LLM 配置节
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/llm/BomModelGatewayTest.java`

**Interfaces:**
- Consumes: `ChatModelFactory` (starter), `BomLlmCallMapper` (P0), `BomLlmProperties`
- Produces: `BomModelGateway` — 统一的 LLM 调用入口，含并发控制、重试、计量

- [ ] **Step 1: 创建 BomLlmProperties**

```java
package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * BOM Agent LLM 节点配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom.llm")
public class BomLlmProperties {
    /** 模型厂商 */
    private String provider = "dashscope";
    /** 模型名 */
    private String modelName = "qwen-max";
    /** API Key */
    private String apiKey;
    /** 自定义端点 */
    private String baseUrl = "";
    /** 温度（列映射要求确定性，默认 0） */
    private double temperature = 0.0;
    /** 最大输出 token */
    private int maxTokens = 4096;
    /** 单 worker LLM 并发上限 */
    private int maxConcurrency = 3;
    /** LLM 调用超时秒数 */
    private int timeoutSeconds = 60;
    /** 结构校验失败重试次数 */
    private int schemaRetries = 2;
    /** HTTP 429/5xx 重试次数 */
    private int httpRetries = 3;
    /** Prompt 版本 */
    private String columnMappingPromptVersion = "v1";
}
```

- [ ] **Step 2: 创建 BomModelGateway**

```java
package com.richard.fyoung.bom.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomLlmProperties;
import com.richard.fyoung.bom.domain.entity.BomLlmCallDO;
import com.richard.fyoung.bom.mapper.BomLlmCallMapper;
import com.richard.fyoung.customerwork.infra.config.ChatModelFactory;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelRequest;
import io.agentscope.core.model.ModelResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.concurrent.Semaphore;

/**
 * BOM Agent LLM 调用网关。
 * <p>通过 starter {@link ChatModelFactory} 构建模型实例，提供：
 * <ul>
 *   <li>并发控制（Semaphore）</li>
 *   <li>HTTP 重试（429/5xx 指数退避）</li>
 *   <li>结构校验重试（校验错误附在下一轮消息中）</li>
 *   <li>调用计量（写 bom_llm_call 表）</li>
 * </ul></p>
 */
@Slf4j
@Component
public class BomModelGateway {

    private final BomLlmProperties llmProperties;
    private final BomLlmCallMapper llmCallMapper;
    private final ObjectMapper objectMapper;
    private Model model;
    private Semaphore concurrencyLimiter;

    public BomModelGateway(BomLlmProperties llmProperties,
                           BomLlmCallMapper llmCallMapper,
                           ObjectMapper objectMapper) {
        this.llmProperties = llmProperties;
        this.llmCallMapper = llmCallMapper;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void init() {
        GenerateOptions options = GenerateOptions.builder()
            .temperature(llmProperties.getTemperature())
            .maxTokens(llmProperties.getMaxTokens())
            .build();
        this.model = ChatModelFactory.build(
            llmProperties.getProvider(),
            llmProperties.getModelName(),
            llmProperties.getApiKey(),
            llmProperties.getBaseUrl(),
            false, // 非流式
            options,
            null, null);
        this.concurrencyLimiter = new Semaphore(llmProperties.getMaxConcurrency());
        log.info("BomModelGateway initialized: provider={}, model={}",
            llmProperties.getProvider(), llmProperties.getModelName());
    }

    /**
     * 执行 LLM 调用（含并发控制、重试、计量）。
     *
     * @param node       节点类型（COLUMN_MAPPING / EXPLAIN）
     * @param jobId      关联任务 ID（可空）
     * @param ownerId    调用者 ID
     * @param systemPrompt 系统提示词
     * @param userPrompt   用户提示词
     * @return 模型输出文本
     */
    public String call(String node, Long jobId, String ownerId,
                       String systemPrompt, String userPrompt) {
        concurrencyLimiter.acquireUninterruptibly();
        long startMs = System.currentTimeMillis();
        int attempt = 0;
        String responseText = null;
        String status = "OK";
        int inputTokens = 0, outputTokens = 0;

        try {
            for (attempt = 1; attempt <= llmProperties.getHttpRetries(); attempt++) {
                try {
                    ModelResponse response = model.call(
                        ModelRequest.builder()
                            .system(systemPrompt)
                            .user(userPrompt)
                            .build());
                    responseText = response.getText();
                    inputTokens = response.getUsage() != null
                        ? response.getUsage().getInputTokens() : 0;
                    outputTokens = response.getUsage() != null
                        ? response.getUsage().getOutputTokens() : 0;
                    break;
                } catch (Exception e) {
                    log.warn("LLM call attempt {} failed: {}", attempt, e.getMessage());
                    if (attempt >= llmProperties.getHttpRetries()) {
                        status = "API_ERROR";
                        throw e;
                    }
                    // 指数退避
                    Thread.sleep((long) Math.pow(2, attempt) * 500);
                }
            }
            return responseText;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status = "TIMEOUT";
            throw new RuntimeException("LLM call interrupted", e);
        } catch (Exception e) {
            if (!"API_ERROR".equals(status)) status = "API_ERROR";
            throw new RuntimeException("LLM call failed after retries: " + e.getMessage(), e);
        } finally {
            concurrencyLimiter.release();
            int latencyMs = (int)(System.currentTimeMillis() - startMs);
            recordCall(node, jobId, ownerId, attempt, inputTokens, outputTokens,
                latencyMs, status, userPrompt, responseText);
        }
    }

    private void recordCall(String node, Long jobId, String ownerId, int attempt,
                            int inputTokens, int outputTokens, int latencyMs,
                            String status, String request, String response) {
        try {
            BomLlmCallDO record = new BomLlmCallDO();
            record.setTenantId(resolveTenantId());
            record.setJobId(jobId);
            record.setOwnerId(ownerId);
            record.setNode(node);
            record.setModel(llmProperties.getModelName());
            record.setPromptVersion(llmProperties.getColumnMappingPromptVersion());
            record.setInputTokens(inputTokens);
            record.setOutputTokens(outputTokens);
            record.setLatencyMs(latencyMs);
            record.setAttempt(attempt);
            record.setStatus(status);
            // 只保存 request 的摘要（前 500 字符），避免占用过多存储
            record.setRequestDigest(request != null && request.length() > 500
                ? request.substring(0, 500) : request);
            record.setResponseText(response);
            record.setCreatedAt(LocalDateTime.now());
            llmCallMapper.insert(record);
        } catch (Exception e) {
            log.warn("Failed to record LLM call: {}", e.getMessage());
        }
    }

    private String resolveTenantId() {
        // 从 TenantContext 获取
        try {
            return com.richard.fyoung.bom.tenant.TenantContext.get();
        } catch (Exception e) {
            return "default";
        }
    }
}
```

**注意**：上述 `model.call(ModelRequest)` 的 API 需要对齐 AgentScope 框架的实际方法签名。实施时需检查 `io.agentscope.core.model.Model` 接口的真实方法名（可能是 `generate()`、`chat()` 或其他）。**必须在实现前查阅 starter 中已有的调用样例**。

- [ ] **Step 3: application.yml 添加 LLM 配置**

```yaml
# application.yml 添加
bom:
  llm:
    provider: ${BOM_LLM_PROVIDER:dashscope}
    model-name: ${BOM_LLM_MODEL:qwen-max}
    api-key: ${BOM_LLM_API_KEY:${DASHSCOPE_API_KEY:}}
    base-url: ${BOM_LLM_BASE_URL:}
    temperature: 0.0
    max-tokens: 4096
    max-concurrency: 3
    timeout-seconds: 60
    schema-retries: 2
    http-retries: 3
    column-mapping-prompt-version: v1
```

- [ ] **Step 4: BomModelGateway 单测（Mock Model）**

用 Mockito mock `Model` 接口，验证：
1. 正常调用：返回文本 + 写入 `bom_llm_call` 记录
2. 重试场景：首次失败、第二次成功
3. 并发控制：超过 maxConcurrency 时阻塞
4. 计量准确：token 数、延迟、状态码

---

### Task 5: 列映射 LLM 节点——ColumnMappingNode（路径 C）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/llm/ColumnMappingNode.java`
- Modify: `customer-bom-server/src/main/resources/prompts/column_mapping/v1.md` — 完善 prompt
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/llm/ColumnMappingNodeTest.java`

**Interfaces:**
- Consumes: `BomModelGateway`, `StandardTemplateFields`, prompt 模板
- Produces: `ColumnMappingNode.infer()` — 完整的路径 C 实现

- [ ] **Step 1: 完善 Prompt 模板 v1.md**

```markdown
# Column Mapping v1

你是一个 BOM（物料清单）文件列映射助手。给定客户 Excel 文件的表头行和数据预览，
你需要推断每一列对应的标准 BOM 字段。

## 任务说明

1. 分析表头行和数据样例，判断每一列最可能对应的标准字段
2. 识别制造商名称和制造商物料编码（MPN）的配对关系
3. 判断数据起始行（跳过标题、空行、说明行）
4. 对低置信度的映射给出简短理由

## 标准目标字段

| 字段名 | 中文名 | 说明 |
|--------|--------|------|
| cust_material_no | 客户物料编码 | 客户自定义的物料编号 |
| cust_material_name | 客户物料名称 | 物料名称/品名 |
| description | 描述/规格 | 参数规格描述，如 "10uF 25V X7R 0805" |
| wrapper | 封装 | 封装形式，如 0603, QFP48 |
| tag_num | 位号 | PCB 位号，如 R1,R2,R5 |
| num | 数量 | 该物料的用量 |
| unit | 单位 | 计量单位，如 PCS, EA |
| material_rank | 物料等级 | A/B/CCRTL |
| board_type | 板别 | 板类型 |
| match_aml | 强制匹配AML | "是" 或 "否" |
| mfr_name_N | 制造商名称N | 第 N 组制造商名称（N=1~10） |
| mpn_N | 制造商物料编码N | 第 N 组 MPN（N=1~10） |
| ignore | 忽略 | 不需要映射的列（如序号、空列） |

## 参考模板（同客户历史映射）

{{reference_profiles}}

## 输入数据

表头候选行号（0-based）：{{header_candidates}}
表头及数据预览（前 12 行）：
{{preview}}

## 输出要求

以严格 JSON 格式输出，不要包含 markdown 代码块标记：

{
  "header_row": <int, 表头行号 0-based>,
  "data_start_row": <int, 数据起始行号 0-based>,
  "mappings": [
    {
      "column": "<列字母, 如 A, B, C>",
      "header": "<该列的表头文本>",
      "target": "<标准字段名 或 ignore>",
      "confidence": <0.0~1.0>,
      "reason": "<简短理由>"
    }
  ],
  "manufacturer_groups": [
    {"group": 1, "mfr_column": "<制造商名称列字母>", "mpn_column": "<MPN 列字母>"}
  ],
  "warnings": ["<如有异常情况的警告信息>"]
}

注意：
1. 至少映射 description、cust_material_no、mpn_1 之一
2. 同一标准字段不得映射两次（制造商组除外）
3. 制造商名称和 MPN 必须成对出现
4. 对不确定的映射，confidence 设为 < 0.8 并给出 reason
```

- [ ] **Step 2: 创建 ColumnMappingNode**

```java
package com.richard.fyoung.bom.llm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import com.richard.fyoung.bom.convert.StandardTemplateFields;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * LLM 列映射推断节点（路径 C）。
 * <p>详设 §6.3: 加载 prompt 模板 → 填充变量 → 调用 BomModelGateway → 解析结构化输出 → 服务端校验。</p>
 */
@Slf4j
@Component
public class ColumnMappingNode {

    private final BomModelGateway gateway;
    private final ObjectMapper objectMapper;

    public ColumnMappingNode(BomModelGateway gateway, ObjectMapper objectMapper) {
        this.gateway = gateway;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行 LLM 列映射推断。
     *
     * @param jobId            关联任务 ID
     * @param ownerId          调用者 ID
     * @param parseResult      Excel 解析结果
     * @param bestCandidate    最优表头候选
     * @param referenceProfiles 参考模板列表（可空）
     * @return 映射结果，失败时返回 null
     */
    public ColumnMappingResult infer(Long jobId, String ownerId,
                                     ExcelParseResult parseResult,
                                     ExcelParseResult.HeaderCandidate bestCandidate,
                                     List<BomColumnProfileDO> referenceProfiles) {
        String prompt = buildPrompt(parseResult, bestCandidate, referenceProfiles);

        String responseText;
        try {
            responseText = gateway.call("COLUMN_MAPPING", jobId, ownerId,
                "你是 BOM 列映射助手。", prompt);
        } catch (Exception e) {
            log.error("LLM column mapping failed for job {}", jobId, e);
            return null;
        }

        // 解析 LLM 输出
        LlmMappingOutput output = parseLlmOutput(responseText);
        if (output == null) return null;

        // 服务端校验
        List<String> violations = validate(output);
        if (!violations.isEmpty()) {
            log.warn("LLM column mapping validation failed: {}", violations);
            // 结构校验失败：可选重试（把校验错误附在下一轮消息中）
            // P2 MVP 先不实现重试，直接返回 null
            return null;
        }

        // 转换为 ColumnMappingResult
        return convertToResult(output, bestCandidate);
    }

    private String buildPrompt(ExcelParseResult parseResult,
                               ExcelParseResult.HeaderCandidate bestCandidate,
                               List<BomColumnProfileDO> referenceProfiles) {
        // 加载 prompt 模板
        String template = loadPromptTemplate();

        // 构造 target_fields（已内置到模板中）

        // 构造参考模板
        String refProfiles = "无";
        if (referenceProfiles != null && !referenceProfiles.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (BomColumnProfileDO p : referenceProfiles) {
                sb.append("- 客户 ").append(p.getCustomerCode())
                  .append(": ").append(p.getMapping()).append("\n");
            }
            refProfiles = sb.toString();
        }

        // 构造预览数据
        StringBuilder preview = new StringBuilder();
        if (parseResult.getPreviewRows() != null) {
            for (Map<String, String> row : parseResult.getPreviewRows()) {
                preview.append(row.values()).append("\n");
            }
        }

        // 构造表头候选
        String headerCandidates = parseResult.getHeaderCandidates().stream()
            .map(c -> String.valueOf(c.getHeaderRow()))
            .reduce((a, b) -> a + ", " + b)
            .orElse("");

        return template
            .replace("{{reference_profiles}}", refProfiles)
            .replace("{{header_candidates}}", headerCandidates)
            .replace("{{preview}}", preview.toString());
    }

    private String loadPromptTemplate() {
        try {
            ClassPathResource resource = new ClassPathResource("prompts/column_mapping/v1.md");
            return new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("Failed to load column mapping prompt template", e);
        }
    }

    // --- LLM 输出解析与校验 ---

    record LlmMappingOutput(
        int headerRow,
        int dataStartRow,
        List<MappingEntry> mappings,
        List<ManufacturerGroup> manufacturerGroups,
        List<String> warnings
    ) {}

    record MappingEntry(String column, String header, String target,
                        double confidence, String reason) {}
    record ManufacturerGroup(int group, String mfrColumn, String mpnColumn) {}

    private LlmMappingOutput parseLlmOutput(String text) {
        try {
            // 清理可能的 markdown 代码块标记
            String json = text.strip();
            if (json.startsWith("```")) {
                json = json.replaceFirst("```[a-z]*\\n?", "").replaceFirst("\\n?```$", "");
            }
            return objectMapper.readValue(json, LlmMappingOutput.class);
        } catch (Exception e) {
            log.error("Failed to parse LLM column mapping output: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 服务端校验（详设 §6.3）。
     */
    private List<String> validate(LlmMappingOutput output) {
        List<String> violations = new ArrayList<>();

        // 1. 至少映射 description、cust_material_no、mpn_1 之一
        Set<String> targets = new HashSet<>();
        for (MappingEntry m : output.mappings()) {
            if (!"ignore".equals(m.target())) targets.add(m.target());
        }
        boolean hasRequired = targets.contains("description")
            || targets.contains("cust_material_no")
            || targets.contains("mpn_1");
        if (!hasRequired) {
            violations.add("至少映射 description、cust_material_no、mpn_1 之一");
        }

        // 2. 同一标准字段不得被映射两次（制造商组除外）
        Map<String, Integer> fieldCount = new HashMap<>();
        for (MappingEntry m : output.mappings()) {
            if ("ignore".equals(m.target())) continue;
            fieldCount.merge(m.target(), 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> e : fieldCount.entrySet()) {
            if (e.getValue() > 1 && !e.getKey().startsWith("mfr_name_")
                    && !e.getKey().startsWith("mpn_")) {
                violations.add("字段 " + e.getKey() + " 被映射了 " + e.getValue() + " 次");
            }
        }

        // 3. 映射的 target 必须是合法的标准字段名
        Set<String> validFields = new HashSet<>(StandardTemplateFields.FIELD_TO_LABEL.keySet());
        validFields.add("ignore");
        for (MappingEntry m : output.mappings()) {
            if (!validFields.contains(m.target())) {
                violations.add("未知标准字段: " + m.target());
            }
        }

        return violations;
    }

    private ColumnMappingResult convertToResult(LlmMappingOutput output,
                                                 ExcelParseResult.HeaderCandidate candidate) {
        ColumnMappingResult result = new ColumnMappingResult();
        result.setSource(ColumnMappingResult.MappingSource.AI);

        Map<String, String> mapping = new LinkedHashMap<>();
        List<String> unmapped = new ArrayList<>();
        double minConfidence = 1.0;

        for (MappingEntry m : output.mappings()) {
            if ("ignore".equals(m.target())) {
                unmapped.add(m.header());
            } else {
                mapping.put(m.target(), m.header());
                minConfidence = Math.min(minConfidence, m.confidence());
            }
        }

        result.setMapping(mapping);
        result.setUnmappedColumns(unmapped);
        result.setConfidence(minConfidence);
        result.setHeaderRow(output.headerRow());
        result.setSheetIndex(candidate.getSheetIndex());
        result.setHeaderSignature(StandardTemplateFields.computeSignature(candidate.getColumns()));
        return result;
    }
}
```

- [ ] **Step 3: 在 ExcelConvertServiceImpl 中接入路径 C**

```java
// ExcelConvertServiceImpl.inferColumnMapping() 中路径 C 部分

private ColumnMappingResult invokeLlmMapping(String customerCode,
        ExcelParseResult parseResult, ExcelParseResult.HeaderCandidate best,
        String signature) {
    // 收集参考模板（同客户最近 3 个）
    List<BomColumnProfileDO> refProfiles = profileMapper.selectList(
        new LambdaQueryWrapper<BomColumnProfileDO>()
            .eq(BomColumnProfileDO::getCustomerCode, customerCode)
            .orderByDesc(BomColumnProfileDO::getUpdatedAt)
            .last("LIMIT 3"));

    ColumnMappingResult llmResult = columnMappingNode.infer(
        null, // jobId 在 PARSING 步骤中暂时不可用，由 ParsingStepHandler 传入
        null, // ownerId
        parseResult, best, refProfiles);

    if (llmResult != null) {
        llmResult.setHeaderSignature(signature);
        log.info("路径 C 完成：LLM 推断列映射，confidence={}", llmResult.getConfidence());
        return llmResult;
    }

    // LLM 也失败，返回空映射，等待用户手动
    log.warn("路径 C 失败：LLM 推断列映射失败，退化为用户手动映射");
    ColumnMappingResult empty = new ColumnMappingResult();
    empty.setSource(ColumnMappingResult.MappingSource.MANUAL);
    empty.setMapping(Map.of());
    empty.setConfidence(0.0);
    empty.setHeaderRow(best.getHeaderRow());
    empty.setSheetIndex(best.getSheetIndex());
    empty.setHeaderSignature(signature);
    empty.setUnmappedColumns(best.getColumns());
    return empty;
}
```

- [ ] **Step 4: ColumnMappingNode 单测**

```java
class ColumnMappingNodeTest {

    @Test
    void parseLlmOutput_validJson() {
        // 给定合法的 LLM JSON 输出，验证解析成功
    }

    @Test
    void parseLlmOutput_withMarkdownCodeBlock() {
        // JSON 被 ``` 包裹时也能解析
    }

    @Test
    void validate_missingRequiredField() {
        // 没有映射 description/cust_material_no/mpn_1 → 校验失败
    }

    @Test
    void validate_duplicateField() {
        // 同一标准字段被映射两次 → 校验失败
    }

    @Test
    void validate_unknownField() {
        // 映射到未知字段名 → 校验失败
    }

    @Test
    void convertToResult_correctStructure() {
        // 验证 LLM 输出正确转换为 ColumnMappingResult
    }
}
```

---

### Task 6: Excel 格式转换——convert 实现

**Files:**
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/impl/ExcelConvertServiceImpl.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/convert/impl/ExcelConvertServiceImplTest.java`（扩展）

**Interfaces:**
- Consumes: `ColumnMappingResult`, `StandardTemplateFields`, Apache POI
- Produces: `convert()` 实现 — 按确认的映射，将客户 Excel 转换为标准 30 列格式

- [ ] **Step 1: 实现 convert()**

```java
@Override
public byte[] convert(InputStream fileInputStream, String fileName, ColumnMappingResult mapping) {
    try (Workbook sourceWorkbook = WorkbookFactory.create(fileInputStream);
         SXSSFWorkbook targetWorkbook = new SXSSFWorkbook(100)) {

        Sheet sourceSheet = sourceWorkbook.getSheetAt(mapping.getSheetIndex());
        SXSSFSheet targetSheet = targetWorkbook.createSheet("BOM");

        // 1. 写标准表头
        Row headerRow = targetSheet.createRow(0);
        List<String> orderedLabels = StandardTemplateFields.ORDERED_LABELS;
        for (int i = 0; i < orderedLabels.size(); i++) {
            headerRow.createCell(i).setCellValue(orderedLabels.get(i));
        }

        // 2. 构建列索引映射：标准字段名 → 源 Excel 列索引
        Map<String, Integer> sourceColIndex = buildSourceColumnIndex(
            sourceSheet, mapping.getHeaderRow(), mapping.getMapping());

        // 3. 逐行转换数据（从 dataStartRow 开始）
        int dataStartRow = mapping.getHeaderRow() + 1;
        int targetRowNum = 1;
        for (int i = dataStartRow; i <= sourceSheet.getLastRowNum(); i++) {
            Row sourceRow = sourceSheet.getRow(i);
            if (sourceRow == null || isEmptyRow(sourceRow)) continue;

            Row targetRow = targetSheet.createRow(targetRowNum++);
            for (int j = 0; j < orderedLabels.size(); j++) {
                String fieldName = getFieldNameByIndex(j);
                Integer srcColIdx = sourceColIndex.get(fieldName);
                if (srcColIdx != null) {
                    Cell srcCell = sourceRow.getCell(srcColIdx);
                    if (srcCell != null) {
                        targetRow.createCell(j).setCellValue(getCellValueAsString(srcCell));
                    }
                }
            }

            // 单位列缺失时默认 PCS
            int unitColIdx = orderedLabels.indexOf("单位");
            Cell unitCell = targetRow.getCell(unitColIdx);
            if (unitCell == null || unitCell.getStringCellValue().isBlank()) {
                targetRow.createCell(unitColIdx).setCellValue("PCS");
            }
        }

        // 4. 输出为字节数组
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        targetWorkbook.write(baos);
        targetWorkbook.dispose(); // 清理临时文件
        return baos.toByteArray();

    } catch (Exception e) {
        throw new RuntimeException("Excel 格式转换失败: " + e.getMessage(), e);
    }
}
```

**关键辅助方法**：

```java
/**
 * 构建 标准字段名 → 源列索引 的映射。
 * mapping 中的 value 是客户列头文本，需要在源 Excel 表头行中找到对应的列索引。
 */
private Map<String, Integer> buildSourceColumnIndex(
        Sheet sheet, int headerRow, Map<String, String> mapping) { ... }

/** 获取单元格的文本值（处理数字、日期、布尔、公式等类型）。 */
private String getCellValueAsString(Cell cell) { ... }

/** 判断是否为空行。 */
private boolean isEmptyRow(Row row) { ... }

/** 根据列序号获取标准字段名。 */
private String getFieldNameByIndex(int index) { ... }
```

- [ ] **Step 2: convert 单测**

```java
@Test
void convert_standardMapping_produces30columns() {
    // 给定标准映射 + 客户 Excel → 输出 Excel 有 30 列标准表头
    byte[] result = service.convert(customStream, "custom.xlsx", confirmedMapping);
    try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(result))) {
        Sheet sheet = wb.getSheetAt(0);
        Row header = sheet.getRow(0);
        assertEquals(30, header.getLastCellNum());
        assertEquals("客户物料编码", header.getCell(0).getStringCellValue());
    }
}

@Test
void convert_missingUnitColumn_defaultsPCS() {
    // 源 Excel 没有单位列 → 转换后单位列填充 PCS
}

@Test
void convert_dataStartsFromCorrectRow() {
    // 表头在第 4 行的 Excel → 数据从第 5 行开始转换
}

@Test
void convert_emptyRows_skipped() {
    // 源 Excel 中间有空行 → 转换后不包含空行
}
```

---

### Task 7: MappingStepHandler P2 增强——自动推进逻辑

**Files:**
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/steps/MappingStepHandler.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/steps/ParsingStepHandler.java` — 传入 jobId 给 LLM
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/pipeline/steps/MappingStepHandlerTest.java`

**Interfaces:**
- Consumes: `BomJobDO.columnMapping`, `BomColumnProfileDO.autoConfirm`
- Produces: 增强后的 `MappingStepHandler` — 路径 A/B 高置信度 + autoConfirm 时自动跳过用户确认

- [ ] **Step 1: 增强 MappingStepHandler**

P1 中 `MappingStepHandler` 是个无条件 `WAIT_USER` 的占位实现。P2 增强：当映射来源为 PROFILE 且客户勾选了"以后自动确认"时，直接执行格式转换 + 触发匹配，跳过用户确认。

```java
@Slf4j
@Component("mappingStepHandler")
@RequiredArgsConstructor
public class MappingStepHandler implements StepHandler {

    private final BomJobMapper jobMapper;
    private final BomColumnProfileMapper profileMapper;
    private final MappingService mappingService;
    private final ObjectMapper objectMapper;

    @Override
    public StepResult execute(BomJobDO job) {
        log.info("job {} mapping step: columnMapping={}",
            job.getJobUuid(),
            job.getColumnMapping() != null ? "pre-filled" : "empty");

        // 检查是否可以自动确认（路径 A/B 高置信度 + autoConfirm）
        if (job.getColumnMapping() != null && job.getProfileId() != null) {
            BomColumnProfileDO profile = profileMapper.selectById(job.getProfileId());
            if (profile != null && Boolean.TRUE.equals(profile.getAutoConfirm())) {
                log.info("job {} auto-confirm mapping from profile {}", job.getJobUuid(), profile.getId());
                try {
                    autoConfirm(job, profile);
                    return StepResult.success("MATCHING_DET");
                } catch (Exception e) {
                    log.error("Auto-confirm failed for job {}, falling back to user confirm",
                        job.getJobUuid(), e);
                }
            }
        }

        // 默认：等待用户确认
        return StepResult.waitUser("MAPPING_PENDING");
    }

    private void autoConfirm(BomJobDO job, BomColumnProfileDO profile) throws Exception {
        // 构造 ConfirmMappingRequest 并调用 MappingService
        Map<String, String> mappings = objectMapper.readValue(
            job.getColumnMapping(), new TypeReference<>() {});

        ConfirmMappingRequest request = new ConfirmMappingRequest();
        request.setHeaderRow(job.getHeaderRow());
        request.setDataStartRow(job.getDataStartRow());
        request.setMappings(mappings);
        request.setSaveProfile(false); // 已有 profile，不需要重复保存
        request.setAutoConfirmNextTime(true);

        mappingService.confirmMapping(job.getJobUuid(), request);
    }
}
```

- [ ] **Step 2: ParsingStepHandler 增强——保存 profileId**

当路径 B 命中时，将 `profileId` 写入 `bom_job`，供 `MappingStepHandler` 判断自动确认。

```java
// ParsingStepHandler.execute() 中，inferColumnMapping 完成后
if (mappingResult.getProfileId() != null) {
    job.setProfileId(mappingResult.getProfileId());
}
```

- [ ] **Step 3: MappingStepHandler 单测**

```java
@Test
void execute_noMapping_waitUser() {
    // columnMapping 为 null → WAIT_USER
}

@Test
void execute_profileWithAutoConfirm_autoAdvances() {
    // 有 profile + autoConfirm=true → SUCCESS → MATCHING_DET
}

@Test
void execute_profileWithoutAutoConfirm_waitUser() {
    // 有 profile + autoConfirm=false → WAIT_USER
}

@Test
void execute_aiMapping_waitUser() {
    // AI 映射（无 profileId）→ WAIT_USER
}
```

---

### Task 8: 端到端集成测试

**Files:**
- Create: `customer-bom-server/src/test/java/com/richard/fyoung/bom/convert/ColumnMappingE2ETest.java`
- Modify: `customer-bom-server/src/test/resources/schema-h2.sql` — 确认 `bom_llm_call` 表兼容

**Interfaces:**
- Consumes: 全部 P2 组件
- Produces: 覆盖三条映射路径的端到端测试

- [ ] **Step 1: 路径 A 端到端测试**

```java
@Test
void e2e_pathA_standardTemplate() {
    // 1. 创建标准模板格式的 Excel
    // 2. parseHeaders → 识别 30 列标准表头
    // 3. inferColumnMapping → 路径 A 命中，confidence=1.0
    // 4. convert → 输出与输入内容一致的标准 Excel
}
```

- [ ] **Step 2: 路径 B 端到端测试**

```java
@Test
void e2e_pathB_customerProfileMatch() {
    // 1. 预插入客户模板（profile）
    // 2. 创建与模板签名一致的 Excel
    // 3. parseHeaders → 识别客户列头
    // 4. inferColumnMapping → 路径 B 命中，confidence=0.95
    // 5. convert → 按映射输出标准 Excel
}
```

- [ ] **Step 3: 路径 C 单测（Mock LLM）**

```java
@Test
void e2e_pathC_llmInference() {
    // 1. Mock BomModelGateway 返回结构化 JSON
    // 2. 创建非标格式的英文列头 Excel
    // 3. parseHeaders → 识别英文列头
    // 4. inferColumnMapping → 路径 A/B 未命中 → 路径 C
    // 5. ColumnMappingNode 调用 → 返回映射结果
    // 6. convert → 按映射输出标准 Excel
}
```

- [ ] **Step 4: convert 完整性测试**

```java
@Test
void convert_roundTrip_dataIntegrity() {
    // 客户 Excel 有 100 行 → convert 后标准 Excel 也有 100 行
    // 每行的关键字段（料号、描述、MPN）值完全一致
}
```

---

### Task 9: 编译验证 + 全量测试 + 提交

- [ ] **Step 1: 编译**
```bash
mvn compile -pl customer-bom-server -am -q
```

- [ ] **Step 2: 运行全部测试**
```bash
mvn test -pl customer-bom-server
```

- [ ] **Step 3: 检查 H2 兼容性**

确认 `bom_llm_call` 和 `bom_column_profile` 表在 H2 schema 中定义正确（已在 P0 schema-h2.sql 中）。

- [ ] **Step 4: 提交**
```bash
git add -A
git commit -m "feat(bom): P2 AI column mapping - Excel parsing, profile matching, LLM inference, format conversion"
```

---

## 实施注意事项

### AgentScope Model API 适配

`BomModelGateway` 使用 `ChatModelFactory.build()` 构建模型。**实施前必须查阅** `io.agentscope.core.model.Model` 接口的真实方法签名：

```java
// 可能的调用方式（需确认）：
// 方式 1: generate(List<Message>)
// 方式 2: call(ModelRequest)
// 方式 3: chat(String system, String user)

// 参考 starter 中已有的调用样例：
// - VisionOcrService.java
// - ConversationTurn.java
// - QualityEvalRunner.java
```

如果接口不兼容，需调整 `BomModelGateway.call()` 的实现。

### POI 内存管理

- 读取用 `WorkbookFactory.create(InputStream)` —— 对小文件可接受
- 写入用 `SXSSFWorkbook(windowSize)` —— 流式写入，避免 OOM
- 超大文件（> 10MB）考虑用 `SAXReader`（事件驱动），但 P2 MVP 暂不实现
- `SXSSFWorkbook` 用后必须调用 `dispose()` 清理临时文件

### 测试策略

| 层次 | 测试类型 | 外部依赖 |
|------|---------|---------|
| `StandardTemplateFields` | 纯单测 | 无 |
| `parseHeaders` / `convert` | POI 单测 | 动态生成的测试 Excel |
| `matchFromProfile` | H2 集成测试 | H2 数据库 |
| `ColumnMappingNode` | Mock 单测 | Mock `BomModelGateway` |
| `BomModelGateway` | Mock 单测 | Mock `Model` |
| 端到端路径 A/B | H2 集成测试 | H2 + 测试 Excel |
| 端到端路径 C | Mock 集成测试 | H2 + Mock LLM |
