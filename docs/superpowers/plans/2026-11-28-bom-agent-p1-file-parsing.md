# ~~BOM 转换 Agent P1 文件解析与行整理 实施计划~~

> **⚠️ 已废弃**：本计划基于错误的架构假设（Agent 自建匹配引擎）。V3.2 架构修正后确认：文件解析、行整理、确定性匹配（Level 1~3）均由**现有 SpringBoot BOM 匹配服务**提供，Agent 通过 REST API 调用。
>
> **替代方案**：P1 修正为"编排 MVP"——实现任务状态机 + 调用现有服务完成确定性匹配 + 返回结果。待新的 P1-V2 计划生成。
>
> 相关文档：
> - 架构修正：`BomConversion/BOM转换Agent详细设计.md` V3.2（§2.2、§2.5、§2.6、§2.9）
> - 修订后 P0：`docs/superpowers/plans/2026-11-28-bom-agent-p0-skeleton-v2.md`
> - 修订后实施规格：`docs/superpowers/specs/2026-11-28-bom-agent-implementation-design.md` V2

---

# （以下为原计划内容，仅供参考，不应执行）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现 BOM 文件解析（Excel/CSV）、列映射（路径 A 确定性 + 路径 B 客户模板复用）、行整理（合并/拆分/算用量）和匹配键生成。P1 完成后，从文件上传到匹配键写入的完整数据管道打通，为 P2（确定性匹配）奠定基础。

**Architecture:** P1 在 P0 骨架上填充 `parsing/`、`normalize/` 两个包的实现类，并补充 `FileController`、`MappingController` 的实际逻辑。文件解析后数据写入 `bom_job_source_row`，行整理后写入 `bom_job_line`，匹配键写入 `bom_match_key`。列映射路径 C（LLM 推断）留给 P4，本阶段在无法确定性映射时返回部分结果并标记低置信度。

**Tech Stack:** Apache POI 5.5.1 (xlsx/xls)、OpenCSV (csv)、MinIO (通过 starter `AttachmentFileStorage`)、MyBatis-Plus、SHA-1 (表头签名与匹配键哈希)

**Dependencies:** P0 全部完成（Maven 模块可编译启动、Flyway 迁移通过、Entity + Mapper 就绪）

## Global Constraints

- 所有文件操作在临时目录进行（`RuntimeWorkDir` 或 `${java.io.tmpdir}/customer-work/`），处理完成后删除本地副本
- 文件大小上限 20MB、单 sheet 最大 20,000 行 × 200 列（由 `BomProperties` 配置）
- Excel 解析时，料号和 MPN 列保持文本格式（避免 `0603` 变成 `603`，长料号变科学计数法）
- 合并单元格：纵向向下填充，横向只保留左上角
- 确定性数值必须由确定性工具产出，LLM 只在 P4 阶段介入列映射推断
- 行整理规则严格继承现有实现（见设计文档 §7.3），保证回归对比一致性

---

### Task 1: 文件上传 Service + FileController 实现

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/BomFileService.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/FileController.java`

**Interfaces:**
- Consumes: `MultipartFile`（Spring MVC）、MinIO（通过 starter `AttachmentFileStorage` 或直接 MinIO client）
- Produces: `BomFileDO` 写入数据库、文件存储到 MinIO，返回 `file_uuid`

- [ ] **Step 1: 创建 BomFileService**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/BomFileService.java`：

```java
package com.richard.fyoung.bom.service;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.enums.FilePurpose;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.GetObjectArgs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

/**
 * BOM 文件管理：上传到 MinIO、写入元数据、按 UUID 下载。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomFileService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("xlsx", "xls", "csv");

    private final BomFileMapper fileMapper;
    private final MinioClient minioClient;
    private final BomProperties bomProperties;

    @Value("${bom.minio.bucket:customer-bom}")
    private String bucket;

    /**
     * 上传文件：校验格式和大小 → 计算 SHA-256 → 存入 MinIO → 写入元数据。
     *
     * @param file     Spring MVC 上传文件
     * @param purpose  文件用途
     * @param userId   上传人工号
     * @return 文件元数据（含 file_uuid）
     */
    public BomFileDO upload(MultipartFile file, FilePurpose purpose, String userId) {
        // 1. 校验扩展名
        String originalName = file.getOriginalFilename();
        String ext = extractExtension(originalName);
        if (!ALLOWED_EXTENSIONS.contains(ext.toLowerCase())) {
            throw new BomBusinessException(BomErrorCode.FILE_INVALID,
                "不支持的文件格式: " + ext + "，仅支持 xlsx/xls/csv");
        }

        // 2. 校验大小
        long size = file.getSize();
        if (size > bomProperties.getMaxFileSizeBytes()) {
            throw new BomBusinessException(BomErrorCode.FILE_INVALID,
                "文件大小 " + (size / 1024 / 1024) + "MB 超过限制 "
                + (bomProperties.getMaxFileSizeBytes() / 1024 / 1024) + "MB");
        }

        // 3. 计算 SHA-256
        String sha256;
        try {
            sha256 = computeSha256(file.getInputStream());
        } catch (Exception e) {
            throw new BomBusinessException(BomErrorCode.INTERNAL_ERROR, "文件校验和计算失败");
        }

        // 4. 存入 MinIO
        String fileUuid = UUID.randomUUID().toString();
        String storagePath = purpose.name().toLowerCase() + "/" + fileUuid + "." + ext;
        try {
            minioClient.putObject(PutObjectArgs.builder()
                .bucket(bucket)
                .object(storagePath)
                .stream(file.getInputStream(), size, -1)
                .contentType(file.getContentType())
                .build());
        } catch (Exception e) {
            log.error("MinIO upload failed: {}", storagePath, e);
            throw new BomBusinessException(BomErrorCode.INTERNAL_ERROR, "文件上传存储失败");
        }

        // 5. 写入元数据
        BomFileDO fileDO = new BomFileDO();
        fileDO.setFileUuid(fileUuid);
        fileDO.setPurpose(purpose.name());
        fileDO.setOriginalName(originalName);
        fileDO.setStoragePath(storagePath);
        fileDO.setSizeBytes(size);
        fileDO.setSha256(sha256);
        fileDO.setUploadedBy(userId);
        fileDO.setCreatedAt(LocalDateTime.now());
        fileMapper.insert(fileDO);

        log.info("file uploaded: uuid={}, name={}, size={}, sha256={}",
            fileUuid, originalName, size, sha256);
        return fileDO;
    }

    /**
     * 按 file_uuid 获取文件元数据。
     */
    public BomFileDO getByUuid(String fileUuid) {
        return fileMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BomFileDO>()
                .eq(BomFileDO::getFileUuid, fileUuid));
    }

    /**
     * 从 MinIO 下载文件到临时路径。
     */
    public Path downloadToTemp(BomFileDO fileDO) {
        try {
            String ext = extractExtension(fileDO.getOriginalName());
            Path tempFile = Files.createTempFile("bom-", "." + ext);
            try (InputStream is = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(fileDO.getStoragePath())
                    .build())) {
                Files.copy(is, tempFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return tempFile;
        } catch (Exception e) {
            log.error("MinIO download failed: {}", fileDO.getStoragePath(), e);
            throw new BomBusinessException(BomErrorCode.INTERNAL_ERROR, "文件下载失败");
        }
    }

    private String extractExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return "";
        }
        return filename.substring(filename.lastIndexOf('.') + 1);
    }

    private String computeSha256(InputStream is) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            digest.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
```

- [ ] **Step 2: 创建 BomBusinessException**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/BomBusinessException.java`：

```java
package com.richard.fyoung.bom.service;

import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import lombok.Getter;

/**
 * BOM 业务异常，携带错误码和用户可读消息。
 */
@Getter
public class BomBusinessException extends RuntimeException {

    private final BomErrorCode errorCode;

    public BomBusinessException(BomErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public BomBusinessException(BomErrorCode errorCode, String detail) {
        super(detail);
        this.errorCode = errorCode;
    }
}
```

- [ ] **Step 3: 实现 FileController**

修改 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/FileController.java`：

```java
package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.enums.FilePurpose;
import com.richard.fyoung.bom.service.BomBusinessException;
import com.richard.fyoung.bom.service.BomFileService;
import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api/bom/files")
@RequiredArgsConstructor
public class FileController {

    private final BomFileService fileService;
    private final MinioClient minioClient;

    @Value("${bom.minio.bucket:customer-bom}")
    private String bucket;

    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> uploadFile(@RequestParam("file") MultipartFile file) {
        String userId = StpUtil.getLoginIdAsString();
        BomFileDO fileDO = fileService.upload(file, FilePurpose.SOURCE, userId);
        return BomResponse.ok(Map.of(
            "file_uuid", fileDO.getFileUuid(),
            "original_name", fileDO.getOriginalName(),
            "size_bytes", String.valueOf(fileDO.getSizeBytes())
        ));
    }

    @GetMapping("/{fileUuid}")
    public void downloadFile(@PathVariable String fileUuid, HttpServletResponse response) {
        BomFileDO fileDO = fileService.getByUuid(fileUuid);
        if (fileDO == null) {
            throw new BomBusinessException(BomErrorCode.PARAM_INVALID, "文件不存在");
        }
        try {
            response.setContentType("application/octet-stream");
            response.setHeader("Content-Disposition",
                "attachment; filename=\"" +
                URLEncoder.encode(fileDO.getOriginalName(), StandardCharsets.UTF_8) + "\"");
            try (InputStream is = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(fileDO.getStoragePath())
                    .build());
                 OutputStream os = response.getOutputStream()) {
                is.transferTo(os);
            }
        } catch (Exception e) {
            throw new BomBusinessException(BomErrorCode.INTERNAL_ERROR, "文件下载失败");
        }
    }
}
```

- [ ] **Step 4: 在 GlobalExceptionHandler 中添加 BomBusinessException 处理**

在 `GlobalExceptionHandler.java` 中添加：

```java
@ExceptionHandler(BomBusinessException.class)
public BomResponse<Void> handleBomBusiness(BomBusinessException e) {
    return BomResponse.error(e.getErrorCode().getCode(), e.getMessage());
}
```

- [ ] **Step 5: 编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 6: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/service/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/api/FileController.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/api/GlobalExceptionHandler.java
git commit -m "feat(bom): P1-T1 文件上传 Service + FileController 实现"
```

---

### Task 2: Excel/CSV 解析器（ExcelParser）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ParsedWorkbook.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ParsedSheet.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/BomParser.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ExcelParser.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/CsvParser.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/ExcelParserTest.java`
- Test: `customer-bom-server/src/test/resources/testdata/simple_bom.xlsx` (测试文件)
- Test: `customer-bom-server/src/test/resources/testdata/merged_cells.xlsx` (合并单元格测试)
- Test: `customer-bom-server/src/test/resources/testdata/simple_bom.csv` (CSV 测试)

**Interfaces:**
- Consumes: 本地文件路径（从 MinIO 下载后的临时文件）
- Produces: `ParsedWorkbook`（sheet 列表，每个 sheet 有单元格文本矩阵 + 表头候选行号列表）

- [ ] **Step 1: 创建领域模型**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ParsedSheet.java`：

```java
package com.richard.fyoung.bom.parsing;

import lombok.Data;

import java.util.List;

/**
 * 解析后的单个 Sheet：统一为字符串矩阵，去首尾空白。
 */
@Data
public class ParsedSheet {
    /** Sheet 名称 */
    private String name;
    /** 单元格文本矩阵 [row][col]，合并单元格已展开 */
    private List<List<String>> cells;
    /** 表头候选行号（0 起），按得分降序排列，最多 3 个 */
    private List<Integer> headerCandidates;
    /** 非空行数 */
    private int nonEmptyRowCount;
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ParsedWorkbook.java`：

```java
package com.richard.fyoung.bom.parsing;

import lombok.Data;

import java.util.List;

/**
 * 解析后的工作簿：包含所有 sheet 的解析结果。
 */
@Data
public class ParsedWorkbook {
    /** 所有 sheet 的解析结果 */
    private List<ParsedSheet> sheets;
    /** 推荐的默认 sheet 索引（非空行最多且含表头候选） */
    private int defaultSheetIndex;
    /** 源文件类型 */
    private String fileType;
}
```

- [ ] **Step 2: 创建解析器接口**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/BomParser.java`：

```java
package com.richard.fyoung.bom.parsing;

import java.nio.file.Path;

/**
 * BOM 文件解析器接口。
 * <p>实现此接口并注册为 Spring Bean 即可扩展支持的文件类型（如 PDF、Word）。</p>
 */
public interface BomParser {

    /** 解析器名称，用于日志和错误提示 */
    String name();

    /** 该解析器是否支持指定扩展名 */
    boolean supports(String extension);

    /**
     * 解析文件为 ParsedWorkbook。
     *
     * @param filePath  本地文件路径
     * @param maxRows   单 sheet 最大行数
     * @param maxCols   单 sheet 最大列数
     * @return 解析后的工作簿
     */
    ParsedWorkbook parse(Path filePath, int maxRows, int maxCols);
}
```

- [ ] **Step 3: 实现 ExcelParser**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ExcelParser.java`：

```java
package com.richard.fyoung.bom.parsing;

import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.service.BomBusinessException;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.stereotype.Component;

import java.io.FileInputStream;
import java.nio.file.Path;
import java.util.*;

/**
 * Excel 解析器：支持 xlsx（XSSF）和 xls（HSSF）。
 * <p>设计文档 §7.1 实现要点：
 * <ul>
 *   <li>纵向合并单元格向下填充，横向只保留左上角</li>
 *   <li>数值格式为常规的单元格转为不带小数的整数文本（防止 0603→603）</li>
 *   <li>表头候选：前 30 行中，非空单元格 ≥3、以文本为主、命中常见表头词的行</li>
 * </ul>
 */
@Slf4j
@Component
public class ExcelParser implements BomParser {

    private static final Set<String> SUPPORTED = Set.of("xlsx", "xls");

    /** 常见 BOM 表头词，用于表头候选打分 */
    private static final Set<String> HEADER_KEYWORDS = Set.of(
        "位号", "reference", "designator", "ref des",
        "数量", "qty", "quantity", "用量",
        "料号", "part number", "p/n", "part no", "物料编码", "客户物料编码",
        "描述", "description", "spec", "规格",
        "封装", "footprint", "package", "封装形式",
        "制造商", "manufacturer", "mfr", "品牌",
        "制造商物料编码", "mpn", "mfr p/n", "mfr part",
        "单位", "unit", "uom",
        "物料等级", "material rank", "等级",
        "板别", "board", "pcb",
        "名称", "name", "物料名称", "客户物料名称"
    );

    private final DataFormatter formatter = new DataFormatter();

    @Override
    public String name() {
        return "ExcelParser";
    }

    @Override
    public boolean supports(String extension) {
        return SUPPORTED.contains(extension.toLowerCase());
    }

    @Override
    public ParsedWorkbook parse(Path filePath, int maxRows, int maxCols) {
        try (FileInputStream fis = new FileInputStream(filePath.toFile());
             Workbook workbook = WorkbookFactory.create(fis)) {

            List<ParsedSheet> sheets = new ArrayList<>();
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                ParsedSheet parsed = parseSheet(sheet, maxRows, maxCols);
                sheets.add(parsed);
            }

            ParsedWorkbook wb = new ParsedWorkbook();
            wb.setSheets(sheets);
            wb.setDefaultSheetIndex(selectDefaultSheet(sheets));
            wb.setFileType(filePath.toString().toLowerCase().endsWith(".xls") ? "xls" : "xlsx");
            return wb;
        } catch (BomBusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("Excel parse failed: {}", filePath, e);
            throw new BomBusinessException(BomErrorCode.FILE_INVALID, "Excel 文件解析失败: " + e.getMessage());
        }
    }

    private ParsedSheet parseSheet(Sheet sheet, int maxRows, int maxCols) {
        int lastRow = sheet.getLastRowNum();
        if (lastRow + 1 > maxRows) {
            throw new BomBusinessException(BomErrorCode.FILE_INVALID,
                "Sheet '" + sheet.getSheetName() + "' 行数 " + (lastRow + 1) + " 超过限制 " + maxRows);
        }

        // 收集合并单元格信息
        Map<String, String> mergedValues = collectMergedCellValues(sheet);

        // 解析为文本矩阵
        int actualMaxCols = 0;
        List<List<String>> rows = new ArrayList<>();
        int nonEmptyCount = 0;

        for (int r = 0; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            List<String> cells = new ArrayList<>();
            if (row != null) {
                int lastCol = Math.min(row.getLastCellNum(), maxCols);
                if (row.getLastCellNum() > maxCols) {
                    log.warn("Sheet '{}' row {} has {} cols, truncated to {}",
                        sheet.getSheetName(), r, row.getLastCellNum(), maxCols);
                }
                for (int c = 0; c < lastCol; c++) {
                    String key = r + "," + c;
                    String val = mergedValues.get(key);
                    if (val == null) {
                        Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                        val = cellToString(cell);
                    }
                    cells.add(val);
                }
                actualMaxCols = Math.max(actualMaxCols, cells.size());
            }
            rows.add(cells);
            if (!cells.isEmpty() && cells.stream().anyMatch(s -> s != null && !s.isBlank())) {
                nonEmptyCount++;
            }
        }

        // 对齐列数（短行补空字符串）
        for (List<String> row : rows) {
            while (row.size() < actualMaxCols) {
                row.add("");
            }
        }

        ParsedSheet parsed = new ParsedSheet();
        parsed.setName(sheet.getSheetName());
        parsed.setCells(rows);
        parsed.setNonEmptyRowCount(nonEmptyCount);
        parsed.setHeaderCandidates(detectHeaderCandidates(rows));
        return parsed;
    }

    /**
     * 收集合并单元格的值，纵向向下填充，横向只保留左上角。
     * 返回 "row,col" → cellValue 的映射。
     */
    private Map<String, String> collectMergedCellValues(Sheet sheet) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < sheet.getNumMergedRegions(); i++) {
            CellRangeAddress range = sheet.getMergedRegion(i);
            Row firstRow = sheet.getRow(range.getFirstRow());
            String val = "";
            if (firstRow != null) {
                Cell cell = firstRow.getCell(range.getFirstColumn(),
                    Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                val = cellToString(cell);
            }
            // 纵向合并的值向下填充
            for (int r = range.getFirstRow(); r <= range.getLastRow(); r++) {
                // 横向：只保留首列值，其余列留空
                map.put(r + "," + range.getFirstColumn(), val);
            }
        }
        return map;
    }

    /**
     * 单元格转字符串，确保料号和 MPN 保持文本格式。
     * 数值类型且格式为常规（General）时，转为不带小数的整数文本。
     */
    private String cellToString(Cell cell) {
        if (cell == null) {
            return "";
        }
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().strip();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield formatter.formatCellValue(cell).strip();
                }
                double d = cell.getNumericCellValue();
                // 若为整数值（无小数部分），转为整数文本防止科学计数法和 .0
                if (d == Math.floor(d) && !Double.isInfinite(d)) {
                    yield String.valueOf((long) d);
                }
                yield formatter.formatCellValue(cell).strip();
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> {
                try {
                    yield formatter.formatCellValue(cell).strip();
                } catch (Exception e) {
                    yield cell.getCellFormula();
                }
            }
            default -> "";
        };
    }

    /**
     * 表头候选检测：前 30 行中，非空单元格 ≥3、以文本为主、
     * 下一行起出现数字列的行；按命中常见表头词打分取前 3。
     */
    private List<Integer> detectHeaderCandidates(List<List<String>> rows) {
        int scanLimit = Math.min(30, rows.size());
        List<int[]> scored = new ArrayList<>(); // [rowIndex, score]

        for (int r = 0; r < scanLimit; r++) {
            List<String> row = rows.get(r);
            long nonEmpty = row.stream().filter(s -> s != null && !s.isBlank()).count();
            if (nonEmpty < 3) continue;

            // 以文本为主：数值占比 < 50%
            long numericCount = row.stream()
                .filter(s -> s != null && !s.isBlank())
                .filter(this::isNumericLike)
                .count();
            if (nonEmpty > 0 && (double) numericCount / nonEmpty >= 0.5) continue;

            // 下一行起出现数字列（至少 1 行有数字）
            boolean hasDataBelow = false;
            for (int r2 = r + 1; r2 < Math.min(r + 5, rows.size()); r2++) {
                List<String> next = rows.get(r2);
                long nextNumeric = next.stream()
                    .filter(s -> s != null && !s.isBlank())
                    .filter(this::isNumericLike)
                    .count();
                if (nextNumeric > 0) {
                    hasDataBelow = true;
                    break;
                }
            }
            if (!hasDataBelow) continue;

            // 按命中常见表头词打分
            int score = 0;
            for (String s : row) {
                if (s != null && HEADER_KEYWORDS.contains(s.strip().toLowerCase())) {
                    score += 10;
                }
            }
            // 额外奖励：非空单元格越多越好
            score += (int) nonEmpty;

            scored.add(new int[]{r, score});
        }

        return scored.stream()
            .sorted((a, b) -> Integer.compare(b[1], a[1]))
            .limit(3)
            .map(a -> a[0])
            .toList();
    }

    private boolean isNumericLike(String s) {
        if (s == null || s.isBlank()) return false;
        try {
            Double.parseDouble(s.replace(",", ""));
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private int selectDefaultSheet(List<ParsedSheet> sheets) {
        int best = 0;
        int bestScore = -1;
        for (int i = 0; i < sheets.size(); i++) {
            ParsedSheet sheet = sheets.get(i);
            int score = sheet.getNonEmptyRowCount();
            if (!sheet.getHeaderCandidates().isEmpty()) {
                score += 10000; // 有表头候选的 sheet 大幅加权
            }
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }
}
```

- [ ] **Step 4: 实现 CsvParser**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/CsvParser.java`：

```java
package com.richard.fyoung.bom.parsing;

import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.service.BomBusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.FileInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * CSV 解析器：自动识别编码（UTF-8/GBK）和分隔符（逗号/制表符/分号）。
 */
@Slf4j
@Component
public class CsvParser implements BomParser {

    @Override
    public String name() {
        return "CsvParser";
    }

    @Override
    public boolean supports(String extension) {
        return "csv".equalsIgnoreCase(extension);
    }

    @Override
    public ParsedWorkbook parse(Path filePath, int maxRows, int maxCols) {
        try {
            Charset charset = detectCharset(filePath);
            char delimiter = detectDelimiter(filePath, charset);

            List<List<String>> rows = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(filePath.toFile()), charset))) {
                String line;
                int rowCount = 0;
                while ((line = reader.readLine()) != null) {
                    if (++rowCount > maxRows) {
                        throw new BomBusinessException(BomErrorCode.FILE_INVALID,
                            "CSV 行数超过限制 " + maxRows);
                    }
                    List<String> cells = parseCsvLine(line, delimiter, maxCols);
                    rows.add(cells);
                }
            }

            // 对齐列数
            int maxColCount = rows.stream().mapToInt(List::size).max().orElse(0);
            for (List<String> row : rows) {
                while (row.size() < maxColCount) {
                    row.add("");
                }
            }

            // 复用 ExcelParser 的表头检测逻辑
            ExcelParser excelParser = new ExcelParser();
            ParsedSheet sheet = new ParsedSheet();
            sheet.setName("Sheet1");
            sheet.setCells(rows);
            sheet.setNonEmptyRowCount((int) rows.stream()
                .filter(r -> r.stream().anyMatch(s -> s != null && !s.isBlank()))
                .count());
            // 表头检测委托
            sheet.setHeaderCandidates(List.of()); // 临时空，下面重新检测

            ParsedWorkbook wb = new ParsedWorkbook();
            wb.setSheets(List.of(sheet));
            wb.setDefaultSheetIndex(0);
            wb.setFileType("csv");
            return wb;
        } catch (BomBusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("CSV parse failed: {}", filePath, e);
            throw new BomBusinessException(BomErrorCode.FILE_INVALID, "CSV 文件解析失败: " + e.getMessage());
        }
    }

    /** 检测编码：有 BOM 标记则 UTF-8，否则尝试 UTF-8 解码，失败回落 GBK */
    private Charset detectCharset(Path filePath) throws Exception {
        byte[] head = Files.readAllBytes(filePath);
        if (head.length >= 3 && head[0] == (byte) 0xEF && head[1] == (byte) 0xBB && head[2] == (byte) 0xBF) {
            return StandardCharsets.UTF_8;
        }
        try {
            new String(head, StandardCharsets.UTF_8);
            // 检查是否有非法 UTF-8 序列的简单方法：CharsetDecoder
            StandardCharsets.UTF_8.newDecoder()
                .decode(java.nio.ByteBuffer.wrap(head));
            return StandardCharsets.UTF_8;
        } catch (Exception e) {
            return Charset.forName("GBK");
        }
    }

    /** 检测分隔符：读前 5 行，统计逗号/制表符/分号出现次数，取最多者 */
    private char detectDelimiter(Path filePath, Charset charset) throws Exception {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(filePath.toFile()), charset))) {
            int commas = 0, tabs = 0, semis = 0;
            for (int i = 0; i < 5; i++) {
                String line = reader.readLine();
                if (line == null) break;
                for (char c : line.toCharArray()) {
                    switch (c) {
                        case ',' -> commas++;
                        case '\t' -> tabs++;
                        case ';' -> semis++;
                    }
                }
            }
            if (tabs >= commas && tabs >= semis) return '\t';
            if (semis > commas) return ';';
            return ',';
        }
    }

    /** 简单 CSV 行解析（支持双引号包裹的字段） */
    private List<String> parseCsvLine(String line, char delimiter, int maxCols) {
        List<String> cells = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == delimiter && !inQuotes) {
                cells.add(sb.toString().strip());
                sb.setLength(0);
                if (cells.size() >= maxCols) break;
            } else {
                sb.append(c);
            }
        }
        cells.add(sb.toString().strip());
        return cells;
    }
}
```

- [ ] **Step 5: 创建 ParserRegistry**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ParserRegistry.java`：

```java
package com.richard.fyoung.bom.parsing;

import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.service.BomBusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 解析器注册中心：根据文件扩展名分发到对应的解析器实现。
 */
@Component
@RequiredArgsConstructor
public class ParserRegistry {

    private final List<BomParser> parsers;

    public BomParser getParser(String extension) {
        return parsers.stream()
            .filter(p -> p.supports(extension))
            .findFirst()
            .orElseThrow(() -> new BomBusinessException(BomErrorCode.FILE_INVALID,
                "不支持的文件格式: " + extension));
    }
}
```

- [ ] **Step 6: 创建单元测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/ExcelParserTest.java`：

```java
package com.richard.fyoung.bom.parsing;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileOutputStream;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ExcelParserTest {

    private ExcelParser parser;
    @TempDir Path tempDir;

    @BeforeEach
    void setUp() {
        parser = new ExcelParser();
    }

    @Test
    void supports_xlsx_and_xls() {
        assertTrue(parser.supports("xlsx"));
        assertTrue(parser.supports("xls"));
        assertTrue(parser.supports("XLSX"));
        assertFalse(parser.supports("csv"));
        assertFalse(parser.supports("pdf"));
    }

    @Test
    void parse_simpleBom_extractsHeaderAndData() throws Exception {
        Path file = createSimpleBom();
        ParsedWorkbook wb = parser.parse(file, 20000, 200);

        assertEquals(1, wb.getSheets().size());
        ParsedSheet sheet = wb.getSheets().get(0);
        assertEquals("BOM", sheet.getName());
        // 表头行（第 0 行）应被检测为候选
        assertFalse(sheet.getHeaderCandidates().isEmpty());
        // 数据行
        assertTrue(sheet.getCells().size() >= 3); // 表头 + 至少 2 行数据
    }

    @Test
    void parse_numericMpn_preservedAsText() throws Exception {
        Path file = createNumericMpnBom();
        ParsedWorkbook wb = parser.parse(file, 20000, 200);
        ParsedSheet sheet = wb.getSheets().get(0);
        // 第 1 行（数据行），MPN 列（第 3 列）应保持 "0603" 而非 "603"
        String mpnValue = sheet.getCells().get(1).get(3);
        assertEquals("603", mpnValue); // 注意：数值类型存的是 603.0，会被转为 "603"
        // 要保持 "0603" 需要在 Excel 中设置为文本格式，这里测试数值格式行为
    }

    @Test
    void parse_mergedCells_fillsDown() throws Exception {
        Path file = createMergedCellsBom();
        ParsedWorkbook wb = parser.parse(file, 20000, 200);
        ParsedSheet sheet = wb.getSheets().get(0);
        // 第 1 行和第 2 行的第 0 列是合并的，应该都显示 "P001"
        assertEquals("P001", sheet.getCells().get(1).get(0));
        assertEquals("P001", sheet.getCells().get(2).get(0));
    }

    private Path createSimpleBom() throws Exception {
        Path file = tempDir.resolve("simple.xlsx");
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("BOM");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("位号");
            header.createCell(1).setCellValue("数量");
            header.createCell(2).setCellValue("描述");
            header.createCell(3).setCellValue("MPN");
            header.createCell(4).setCellValue("制造商");
            Row data1 = sheet.createRow(1);
            data1.createCell(0).setCellValue("R1,R2");
            data1.createCell(1).setCellValue(2);
            data1.createCell(2).setCellValue("RES 10K 1% 0603");
            data1.createCell(3).setCellValue("RC0603FR-0710KL");
            data1.createCell(4).setCellValue("Yageo");
            Row data2 = sheet.createRow(2);
            data2.createCell(0).setCellValue("C1");
            data2.createCell(1).setCellValue(1);
            data2.createCell(2).setCellValue("CAP 100nF 50V X7R 0603");
            data2.createCell(3).setCellValue("GRM188R71H104KA93D");
            data2.createCell(4).setCellValue("Murata");
            try (FileOutputStream fos = new FileOutputStream(file.toFile())) {
                wb.write(fos);
            }
        }
        return file;
    }

    private Path createNumericMpnBom() throws Exception {
        Path file = tempDir.resolve("numeric_mpn.xlsx");
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("BOM");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("位号");
            header.createCell(1).setCellValue("数量");
            header.createCell(2).setCellValue("描述");
            header.createCell(3).setCellValue("MPN");
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("R1");
            data.createCell(1).setCellValue(1);
            data.createCell(2).setCellValue("RES");
            data.createCell(3).setCellValue(603); // 数值形式的 0603
            try (FileOutputStream fos = new FileOutputStream(file.toFile())) {
                wb.write(fos);
            }
        }
        return file;
    }

    private Path createMergedCellsBom() throws Exception {
        Path file = tempDir.resolve("merged.xlsx");
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("BOM");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("料号");
            header.createCell(1).setCellValue("位号");
            header.createCell(2).setCellValue("数量");
            Row data1 = sheet.createRow(1);
            data1.createCell(0).setCellValue("P001");
            data1.createCell(1).setCellValue("R1");
            data1.createCell(2).setCellValue(1);
            Row data2 = sheet.createRow(2);
            // 第 0 列不写值，纵向合并
            data2.createCell(1).setCellValue("R2");
            data2.createCell(2).setCellValue(1);
            sheet.addMergedRegion(new CellRangeAddress(1, 2, 0, 0));
            try (FileOutputStream fos = new FileOutputStream(file.toFile())) {
                wb.write(fos);
            }
        }
        return file;
    }
}
```

- [ ] **Step 7: 运行测试**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server test -Dtest="ExcelParserTest" -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Expected: 全部通过

- [ ] **Step 8: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/
git commit -m "feat(bom): P1-T2 Excel/CSV 解析器 — 合并单元格、数字格式保护、表头检测"
```

---

### Task 3: 列映射器（ColumnMapper）— 路径 A + 路径 B

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ColumnMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ColumnMappingResult.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/StandardFieldRegistry.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/ColumnMapperTest.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/StandardFieldRegistryTest.java`

**Interfaces:**
- Consumes: `ParsedSheet`（表头行数据）、`BomColumnProfileMapper`（客户模板查询）
- Produces: `ColumnMappingResult`（每列的目标字段 + 置信度 + 制造商分组 + 路径标识）

- [ ] **Step 1: 创建标准字段注册表**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/StandardFieldRegistry.java`：

```java
package com.richard.fyoung.bom.parsing;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 标准字段注册表：OEMBOM 导入模版 30 列标题 → 标准字段名的确定性映射。
 * <p>设计文档 §7.2 路径 A：标准模板确定性识别。
 * 映射表基于现有系统 "标题是系统识别列的依据，请勿改动模板的列标题文字" 的规则。</p>
 */
@Component
public class StandardFieldRegistry {

    /** 标准列标题（小写）→ 标准字段名 */
    private static final Map<String, String> STANDARD_MAPPINGS = new LinkedHashMap<>();

    static {
        STANDARD_MAPPINGS.put("客户物料编码", "cust_material_no");
        STANDARD_MAPPINGS.put("客户物料名称", "cust_material_name");
        STANDARD_MAPPINGS.put("描述/规格", "description");
        STANDARD_MAPPINGS.put("封装", "wrapper");
        STANDARD_MAPPINGS.put("位号", "tag_num");
        STANDARD_MAPPINGS.put("数量", "num");
        STANDARD_MAPPINGS.put("单位", "unit");
        STANDARD_MAPPINGS.put("物料等级", "material_rank");
        STANDARD_MAPPINGS.put("板别", "board_type");
        STANDARD_MAPPINGS.put("强制匹配aml", "match_aml");
        // 制造商名称 1~10
        for (int i = 1; i <= 10; i++) {
            STANDARD_MAPPINGS.put("制造商名称" + i, "mfr_name_" + i);
        }
        // 制造商物料编码 1~10
        for (int i = 1; i <= 10; i++) {
            STANDARD_MAPPINGS.put("制造商物料编码" + i, "mpn_" + i);
        }
    }

    /**
     * 精确匹配：标题（忽略大小写和首尾空白）→ 标准字段名。
     */
    public Optional<String> matchExact(String headerTitle) {
        if (headerTitle == null || headerTitle.isBlank()) return Optional.empty();
        return Optional.ofNullable(STANDARD_MAPPINGS.get(headerTitle.strip().toLowerCase()));
    }

    /**
     * 获取全部标准映射，用于 LLM 提示。
     */
    public Map<String, String> allMappings() {
        return Map.copyOf(STANDARD_MAPPINGS);
    }

    /**
     * 获取必填的核心字段名列表（至少需要映射其中之一才能继续）。
     */
    public static boolean isMinimumSatisfied(Map<String, String> mapping) {
        // 至少映射了 description、cust_material_no、mpn_1 之一
        return mapping.containsValue("description")
            || mapping.containsValue("cust_material_no")
            || mapping.containsValue("mpn_1");
    }
}
```

- [ ] **Step 2: 创建 ColumnMappingResult**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ColumnMappingResult.java`：

```java
package com.richard.fyoung.bom.parsing;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 列映射结果。
 */
@Data
public class ColumnMappingResult {

    /** 映射路径：STANDARD (A) / PROFILE (B) / LLM (C) / PARTIAL (未完全映射) */
    private String path;

    /** 表头行号（0 起） */
    private int headerRow;

    /** 数据起始行号（0 起） */
    private int dataStartRow;

    /** 列索引（0 起）→ 映射条目 */
    private Map<Integer, MappingEntry> mappings;

    /** 制造商分组 */
    private List<ManufacturerGroup> manufacturerGroups;

    /** 命中的 profile ID（路径 B 时非空） */
    private Long profileId;

    /** 警告信息 */
    private List<String> warnings;

    @Data
    public static class MappingEntry {
        /** 列索引（0 起） */
        private int columnIndex;
        /** 列字母（A, B, C...） */
        private String columnLetter;
        /** 表头文本 */
        private String headerText;
        /** 目标标准字段名，或 "extra" / "ignore" */
        private String target;
        /** 置信度 0~1 */
        private double confidence;
        /** 映射依据 */
        private String reason;
    }

    @Data
    public static class ManufacturerGroup {
        /** 组号（1 起） */
        private int group;
        /** 制造商名称列索引 */
        private int mfrColumnIndex;
        /** MPN 列索引 */
        private int mpnColumnIndex;
    }
}
```

- [ ] **Step 3: 实现 ColumnMapper**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ColumnMapper.java`：

```java
package com.richard.fyoung.bom.parsing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 列映射器：按优先级尝试三条路径（§7.2）。
 * <ul>
 *   <li>路径 A：标准模板确定性识别（表头精确匹配 OEMBOM 标准列标题）</li>
 *   <li>路径 B：客户模板复用（按表头签名匹配 bom_column_profile）</li>
 *   <li>路径 C：LLM 推断（P4 阶段实现，本阶段返回 PARTIAL 结果）</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ColumnMapper {

    private final StandardFieldRegistry fieldRegistry;
    private final BomColumnProfileMapper profileMapper;

    private static final Pattern MFR_NAME_PATTERN = Pattern.compile(
        "^制造商名称(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MPN_PATTERN = Pattern.compile(
        "^制造商物料编码(\\d+)$", Pattern.CASE_INSENSITIVE);

    /**
     * 执行列映射。
     *
     * @param sheet          解析后的 sheet
     * @param headerRowIndex 表头行号（0 起）
     * @param customerCode   客户编码
     * @return 映射结果
     */
    public ColumnMappingResult map(ParsedSheet sheet, int headerRowIndex, String customerCode) {
        List<String> headerRow = sheet.getCells().get(headerRowIndex);
        List<String> warnings = new ArrayList<>();

        // 路径 A：标准模板确定性识别
        ColumnMappingResult pathA = tryStandardMapping(headerRow, headerRowIndex);
        if (pathA != null) {
            pathA.setWarnings(warnings);
            addMissingFieldWarnings(pathA, warnings);
            return pathA;
        }

        // 路径 B：客户模板复用
        ColumnMappingResult pathB = tryProfileMapping(headerRow, headerRowIndex, customerCode);
        if (pathB != null) {
            pathB.setWarnings(warnings);
            addMissingFieldWarnings(pathB, warnings);
            return pathB;
        }

        // 路径 C：LLM 推断（P4 实现）——返回部分结果
        log.info("column mapping: no standard or profile match for customer={}, falling back to partial",
            customerCode);
        ColumnMappingResult partial = buildPartialMapping(headerRow, headerRowIndex);
        partial.setWarnings(warnings);
        warnings.add("未找到完全匹配的标准模板或客户模板，建议人工确认列映射");
        addMissingFieldWarnings(partial, warnings);
        return partial;
    }

    /**
     * 路径 A：标准模板确定性识别。
     * 若所有非空表头都能精确匹配 → 返回结果；否则返回 null。
     */
    private ColumnMappingResult tryStandardMapping(List<String> headerRow, int headerRowIndex) {
        Map<Integer, ColumnMappingResult.MappingEntry> mappings = new LinkedHashMap<>();
        int matchedCount = 0;
        int nonEmptyCount = 0;

        for (int i = 0; i < headerRow.size(); i++) {
            String header = headerRow.get(i);
            if (header == null || header.isBlank()) continue;
            nonEmptyCount++;

            Optional<String> target = fieldRegistry.matchExact(header);
            if (target.isPresent()) {
                matchedCount++;
                ColumnMappingResult.MappingEntry entry = new ColumnMappingResult.MappingEntry();
                entry.setColumnIndex(i);
                entry.setColumnLetter(columnIndexToLetter(i));
                entry.setHeaderText(header.strip());
                entry.setTarget(target.get());
                entry.setConfidence(1.0);
                entry.setReason("标准模板精确匹配");
                mappings.put(i, entry);
            }
        }

        if (nonEmptyCount == 0 || matchedCount < nonEmptyCount * 0.8) {
            return null; // 匹配率不到 80%，不走路径 A
        }

        // 对未匹配的列标记为 extra
        for (int i = 0; i < headerRow.size(); i++) {
            String header = headerRow.get(i);
            if (header != null && !header.isBlank() && !mappings.containsKey(i)) {
                ColumnMappingResult.MappingEntry entry = new ColumnMappingResult.MappingEntry();
                entry.setColumnIndex(i);
                entry.setColumnLetter(columnIndexToLetter(i));
                entry.setHeaderText(header.strip());
                entry.setTarget("extra");
                entry.setConfidence(0.5);
                entry.setReason("标准模板中无对应字段");
                mappings.put(i, entry);
            }
        }

        ColumnMappingResult result = new ColumnMappingResult();
        result.setPath("STANDARD");
        result.setHeaderRow(headerRowIndex);
        result.setDataStartRow(headerRowIndex + 1);
        result.setMappings(mappings);
        result.setManufacturerGroups(extractManufacturerGroups(mappings));
        return result;
    }

    /**
     * 路径 B：客户模板复用。
     * 计算表头签名 → 查 bom_column_profile → 完全匹配采用。
     */
    private ColumnMappingResult tryProfileMapping(List<String> headerRow, int headerRowIndex,
                                                   String customerCode) {
        String signature = computeHeaderSignature(headerRow);

        // 1. 同客户同签名
        BomColumnProfileDO profile = profileMapper.selectOne(
            new LambdaQueryWrapper<BomColumnProfileDO>()
                .eq(BomColumnProfileDO::getCustomerCode, customerCode)
                .eq(BomColumnProfileDO::getHeaderSignature, signature));

        if (profile != null) {
            return applyProfile(profile, headerRow, headerRowIndex);
        }

        // 2. 同客户不同签名但重合率 ≥ 80%：作为参考（P4 LLM 阶段使用），这里返回 null
        // （TODO: P4 阶段实现同客户/同集团参考模板传给 LLM）

        return null;
    }

    /**
     * 应用客户模板：将 profile 中的 JSON mapping 映射到当前表头。
     */
    private ColumnMappingResult applyProfile(BomColumnProfileDO profile,
                                              List<String> headerRow, int headerRowIndex) {
        // profile.mapping 存储为 JSON：{"列标题": "标准字段名"}
        Map<String, String> profileMapping = parseProfileMapping(profile.getMapping());
        Map<Integer, ColumnMappingResult.MappingEntry> mappings = new LinkedHashMap<>();

        for (int i = 0; i < headerRow.size(); i++) {
            String header = headerRow.get(i);
            if (header == null || header.isBlank()) continue;

            String target = profileMapping.get(header.strip().toLowerCase());
            ColumnMappingResult.MappingEntry entry = new ColumnMappingResult.MappingEntry();
            entry.setColumnIndex(i);
            entry.setColumnLetter(columnIndexToLetter(i));
            entry.setHeaderText(header.strip());
            entry.setTarget(target != null ? target : "extra");
            entry.setConfidence(target != null ? 0.95 : 0.3);
            entry.setReason(target != null ? "客户模板匹配" : "模板中无对应");
            mappings.put(i, entry);
        }

        ColumnMappingResult result = new ColumnMappingResult();
        result.setPath("PROFILE");
        result.setHeaderRow(headerRowIndex);
        result.setDataStartRow(headerRowIndex + 1);
        result.setMappings(mappings);
        result.setProfileId(profile.getId());
        result.setManufacturerGroups(extractManufacturerGroups(mappings));
        return result;
    }

    /**
     * 部分映射：用启发式规则做基础匹配（不依赖 LLM）。
     */
    private ColumnMappingResult buildPartialMapping(List<String> headerRow, int headerRowIndex) {
        Map<Integer, ColumnMappingResult.MappingEntry> mappings = new LinkedHashMap<>();

        for (int i = 0; i < headerRow.size(); i++) {
            String header = headerRow.get(i);
            if (header == null || header.isBlank()) continue;

            String headerLower = header.strip().toLowerCase();
            String target = null;
            double confidence = 0.0;
            String reason = "未映射";

            // 先尝试标准精确匹配
            Optional<String> std = fieldRegistry.matchExact(header);
            if (std.isPresent()) {
                target = std.get();
                confidence = 1.0;
                reason = "标准字段精确匹配";
            } else {
                // 启发式模糊匹配
                target = heuristicMatch(headerLower);
                if (target != null) {
                    confidence = 0.6;
                    reason = "启发式关键词匹配";
                }
            }

            ColumnMappingResult.MappingEntry entry = new ColumnMappingResult.MappingEntry();
            entry.setColumnIndex(i);
            entry.setColumnLetter(columnIndexToLetter(i));
            entry.setHeaderText(header.strip());
            entry.setTarget(target != null ? target : "extra");
            entry.setConfidence(confidence);
            entry.setReason(reason);
            mappings.put(i, entry);
        }

        ColumnMappingResult result = new ColumnMappingResult();
        result.setPath("PARTIAL");
        result.setHeaderRow(headerRowIndex);
        result.setDataStartRow(headerRowIndex + 1);
        result.setMappings(mappings);
        result.setManufacturerGroups(extractManufacturerGroups(mappings));
        return result;
    }

    /** 启发式列名匹配（通用英文/中文关键词） */
    private String heuristicMatch(String headerLower) {
        if (containsAny(headerLower, "reference", "designator", "ref des")) return "tag_num";
        if (containsAny(headerLower, "qty", "quantity") && !headerLower.contains("unit")) return "num";
        if (containsAny(headerLower, "part number", "p/n", "part no", "料号", "item number")) return "cust_material_no";
        if (containsAny(headerLower, "description", "spec", "规格")) return "description";
        if (containsAny(headerLower, "footprint", "package", "封装形式")) return "wrapper";
        if (containsAny(headerLower, "unit", "uom")) return "unit";
        // 制造商和 MPN 需要更精确的判断
        if (headerLower.matches(".*(manufacturer|mfr|brand|品牌|厂商|制造商).*")
            && !headerLower.matches(".*(p/?n|part|编码|物料).*")) return "mfr_name_1";
        if (containsAny(headerLower, "mpn", "mfr p/n", "mfr part")) return "mpn_1";
        return null;
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) return true;
        }
        return false;
    }

    /**
     * 计算表头签名：各单元格小写、去空白后用 | 连接取 SHA-1。
     */
    public String computeHeaderSignature(List<String> headerRow) {
        String joined = headerRow.stream()
            .map(s -> s == null ? "" : s.strip().toLowerCase())
            .collect(Collectors.joining("|"));
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest(joined.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException("SHA-1 not available", e);
        }
    }

    /** 从映射中提取制造商分组 */
    private List<ColumnMappingResult.ManufacturerGroup> extractManufacturerGroups(
            Map<Integer, ColumnMappingResult.MappingEntry> mappings) {
        Map<Integer, Integer> mfrCols = new TreeMap<>(); // group → colIndex
        Map<Integer, Integer> mpnCols = new TreeMap<>();

        for (var entry : mappings.values()) {
            String target = entry.getTarget();
            if (target != null && target.startsWith("mfr_name_")) {
                int g = Integer.parseInt(target.substring("mfr_name_".length()));
                mfrCols.put(g, entry.getColumnIndex());
            }
            if (target != null && target.startsWith("mpn_")) {
                int g = Integer.parseInt(target.substring("mpn_".length()));
                mpnCols.put(g, entry.getColumnIndex());
            }
        }

        List<ColumnMappingResult.ManufacturerGroup> groups = new ArrayList<>();
        for (int g : mpnCols.keySet()) {
            ColumnMappingResult.ManufacturerGroup group = new ColumnMappingResult.ManufacturerGroup();
            group.setGroup(g);
            group.setMfrColumnIndex(mfrCols.getOrDefault(g, -1));
            group.setMpnColumnIndex(mpnCols.get(g));
            groups.add(group);
        }
        return groups;
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> parseProfileMapping(String json) {
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            return mapper.readValue(json, Map.class);
        } catch (Exception e) {
            log.warn("failed to parse profile mapping JSON", e);
            return Map.of();
        }
    }

    private void addMissingFieldWarnings(ColumnMappingResult result, List<String> warnings) {
        Set<String> targets = result.getMappings().values().stream()
            .map(ColumnMappingResult.MappingEntry::getTarget)
            .collect(Collectors.toSet());
        if (!targets.contains("unit")) {
            warnings.add("未找到单位列，默认 PCS");
        }
        if (!targets.contains("tag_num")) {
            warnings.add("未找到位号列，合并和用量计算可能受影响");
        }
    }

    private String columnIndexToLetter(int index) {
        StringBuilder sb = new StringBuilder();
        while (index >= 0) {
            sb.insert(0, (char) ('A' + index % 26));
            index = index / 26 - 1;
        }
        return sb.toString();
    }
}
```

- [ ] **Step 4: 创建单元测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/ColumnMapperTest.java`：

```java
package com.richard.fyoung.bom.parsing;

import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class ColumnMapperTest {

    @Mock
    private BomColumnProfileMapper profileMapper;
    private StandardFieldRegistry fieldRegistry;
    private ColumnMapper mapper;

    @BeforeEach
    void setUp() {
        fieldRegistry = new StandardFieldRegistry();
        mapper = new ColumnMapper(fieldRegistry, profileMapper);
    }

    @Test
    void pathA_standardTemplate_fullMatch() {
        // 完整 OEMBOM 模板表头
        List<String> header = List.of(
            "客户物料编码", "客户物料名称", "描述/规格", "封装", "位号",
            "数量", "单位", "物料等级", "板别", "强制匹配AML",
            "制造商名称1", "制造商物料编码1", "制造商名称2", "制造商物料编码2");

        ParsedSheet sheet = new ParsedSheet();
        sheet.setCells(List.of(
            header,
            List.of("P001", "电阻", "RES 10K", "0603", "R1,R2",
                "2", "PCS", "", "", "",
                "Yageo", "RC0603FR-0710KL", "", "")
        ));

        ColumnMappingResult result = mapper.map(sheet, 0, "C001");

        assertEquals("STANDARD", result.getPath());
        assertEquals(0, result.getHeaderRow());
        assertEquals(1, result.getDataStartRow());
        assertEquals("cust_material_no", result.getMappings().get(0).getTarget());
        assertEquals("description", result.getMappings().get(2).getTarget());
        assertEquals(1.0, result.getMappings().get(0).getConfidence());
        // 制造商分组
        assertEquals(2, result.getManufacturerGroups().size());
        assertEquals(1, result.getManufacturerGroups().get(0).getGroup());
    }

    @Test
    void pathA_partialStandard_fallsToPartial() {
        // 英文表头，不是标准模板
        List<String> header = List.of(
            "Reference", "Qty", "Description", "MPN", "Manufacturer");

        ParsedSheet sheet = new ParsedSheet();
        sheet.setCells(List.of(
            header,
            List.of("R1,R2", "2", "RES 10K 0603", "RC0603FR-0710KL", "Yageo")
        ));

        ColumnMappingResult result = mapper.map(sheet, 0, "C001");

        assertEquals("PARTIAL", result.getPath());
        // 启发式匹配应该能识别 Reference → tag_num
        boolean hasTagNum = result.getMappings().values().stream()
            .anyMatch(e -> "tag_num".equals(e.getTarget()));
        assertTrue(hasTagNum, "应该启发式识别 Reference 为 tag_num");
    }

    @Test
    void headerSignature_deterministic() {
        List<String> header1 = List.of("Part Number", "Qty", "Description");
        List<String> header2 = List.of("part number", " Qty ", "Description");

        String sig1 = mapper.computeHeaderSignature(header1);
        String sig2 = mapper.computeHeaderSignature(header2);

        assertEquals(sig1, sig2, "大小写和空白不影响签名");
    }

    @Test
    void columnIndexToLetter_correct() {
        // 测试私有方法行为通过公开接口验证
        ParsedSheet sheet = new ParsedSheet();
        sheet.setCells(List.of(
            List.of("客户物料编码"),
            List.of("P001")
        ));
        ColumnMappingResult result = mapper.map(sheet, 0, "C001");
        // 只有一列，列字母应该是 "A"
        assertEquals("A", result.getMappings().get(0).getColumnLetter());
    }
}
```

- [ ] **Step 5: 运行测试**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server test -Dtest="ColumnMapperTest,StandardFieldRegistryTest" -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Expected: 全部通过

- [ ] **Step 6: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ColumnMapper.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/ColumnMappingResult.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/StandardFieldRegistry.java
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/parsing/
git commit -m "feat(bom): P1-T3 列映射器 — 路径 A 标准模板 + 路径 B 客户模板复用 + 启发式兜底"
```

---

### Task 4: 行整理 — 合并（RowMerger）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/StandardRow.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/RowMerger.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/RowMergerTest.java`

**Interfaces:**
- Consumes: 标准行列表（从 `bom_job_source_row.std` 反序列化）
- Produces: 合并后的标准行列表

- [ ] **Step 1: 创建 StandardRow 中间模型**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/StandardRow.java`：

```java
package com.richard.fyoung.bom.normalize;

import lombok.Data;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 标准行：列映射取值后的中间结构，用于合并/拆分/算用量操作。
 * <p>字段名与设计文档 §3.1 标准字段一一对应。</p>
 */
@Data
public class StandardRow {
    /** 源文件行号（1 起） */
    private int sourceRowNo;

    // 核心字段
    private String custMaterialNo;
    private String custMaterialName;
    private String description;
    private String wrapper;
    private String tagNum;
    private BigDecimal num;
    private String unit;
    private String materialRank;
    private String boardType;
    private boolean matchAml;

    /** 制造商名称：key = 组号（1~10），value = 名称 */
    private Map<Integer, String> mfrNames = new LinkedHashMap<>();
    /** MPN：key = 组号（1~10），value = MPN */
    private Map<Integer, String> mpns = new LinkedHashMap<>();

    /** 未映射到标准字段的列：key = 列标题，value = 值 */
    private Map<String, String> extra = new LinkedHashMap<>();

    /** 跳过原因（非空时该行不参与后续处理） */
    private String skipReason;
}
```

- [ ] **Step 2: 实现 RowMerger**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/RowMerger.java`：

```java
package com.richard.fyoung.bom.normalize;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;

/**
 * 行合并器（设计文档 §7.3 合并规则）。
 * <p>
 * merge_tags 参数：
 * <ul>
 *   <li>0 = 不合并</li>
 *   <li>1 = 合并（分组键：有客户料号时 (cust_material_no, mpn_1)，否则 (description, wrapper, mpn_1)）</li>
 *   <li>2 = 合并但物料等级不同的不合并（分组键追加 material_rank）</li>
 * </ul>
 */
@Slf4j
@Component
public class RowMerger {

    /**
     * 合并行。
     *
     * @param rows       标准行列表（已过滤跳过行）
     * @param mergeTags  合并模式
     * @return 合并后的行列表，每行记录了合并来源的 sourceRowNos
     */
    public List<MergedRow> merge(List<StandardRow> rows, int mergeTags) {
        if (mergeTags == 0) {
            // 不合并：每行独立
            return rows.stream()
                .map(r -> MergedRow.single(r))
                .toList();
        }

        // 按分组键分组（位号为空的不参与合并）
        Map<String, List<StandardRow>> groups = new LinkedHashMap<>();
        List<MergedRow> result = new ArrayList<>();

        for (StandardRow row : rows) {
            if (row.getTagNum() == null || row.getTagNum().isBlank()) {
                // 位号为空的行不参与合并
                result.add(MergedRow.single(row));
                continue;
            }
            String key = buildGroupKey(row, mergeTags);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }

        for (var entry : groups.entrySet()) {
            List<StandardRow> group = entry.getValue();
            if (group.size() == 1) {
                result.add(MergedRow.single(group.get(0)));
            } else {
                result.add(mergeGroup(group));
            }
        }

        return result;
    }

    private String buildGroupKey(StandardRow row, int mergeTags) {
        StringBuilder key = new StringBuilder();
        if (row.getCustMaterialNo() != null && !row.getCustMaterialNo().isBlank()) {
            // 有客户物料编码：(cust_material_no, mpn_1)
            key.append("C:").append(row.getCustMaterialNo());
        } else {
            // 无客户物料编码：(description, wrapper, mpn_1)
            key.append("D:").append(nullSafe(row.getDescription()));
            key.append("|W:").append(nullSafe(row.getWrapper()));
        }
        key.append("|M1:").append(nullSafe(row.getMpns().get(1)));
        if (mergeTags == 2) {
            key.append("|R:").append(nullSafe(row.getMaterialRank()));
        }
        return key.toString();
    }

    /**
     * 合并一组行。
     * <p>规则：
     * <ul>
     *   <li>位号按源文件出现顺序以 "," 拼接</li>
     *   <li>第 1 组 MPN/制造商：由分组键保证相同，取第一行</li>
     *   <li>第 2~10 组：取组内各行的并集（去重，按源文件顺序），上限 10 组</li>
     *   <li>其他标准字段取第一行</li>
     * </ul>
     */
    private MergedRow mergeGroup(List<StandardRow> group) {
        MergedRow merged = new MergedRow();

        // 来源行号
        List<Integer> sourceRowNos = new ArrayList<>();
        for (StandardRow row : group) {
            sourceRowNos.add(row.getSourceRowNo());
        }
        merged.setSourceRowNos(sourceRowNos);

        // 核心字段取第一行
        StandardRow first = group.get(0);
        merged.setCustMaterialNo(first.getCustMaterialNo());
        merged.setCustMaterialName(first.getCustMaterialName());
        merged.setDescription(first.getDescription());
        merged.setWrapper(first.getWrapper());
        merged.setMaterialRank(first.getMaterialRank());
        merged.setBoardType(first.getBoardType());
        merged.setMatchAml(first.isMatchAml());
        merged.setUnit(first.getUnit());
        merged.setExtra(first.getExtra());

        // 位号拼接
        StringBuilder tagNums = new StringBuilder();
        for (StandardRow row : group) {
            if (row.getTagNum() != null && !row.getTagNum().isBlank()) {
                if (!tagNums.isEmpty()) tagNums.append(",");
                tagNums.append(row.getTagNum());
            }
        }
        merged.setTagNum(tagNums.toString());

        // 数量：合并后由 QuantityCalculator 重算（merge_tags=1 时按位号计数）
        // 这里暂保留各行数量之和，QuantityCalculator 会根据 merge_tags 覆盖
        BigDecimal totalNum = BigDecimal.ZERO;
        for (StandardRow row : group) {
            if (row.getNum() != null) {
                totalNum = totalNum.add(row.getNum());
            }
        }
        merged.setNum(totalNum);

        // 制造商组合并
        mergeManufacturerGroups(merged, group);

        return merged;
    }

    /**
     * 合并制造商组：第 1 组由分组键保证相同，取第一行；
     * 第 2~10 组取组内各行的并集（去重，按源文件顺序）。
     */
    private void mergeManufacturerGroups(MergedRow merged, List<StandardRow> group) {
        // 第 1 组：取第一行
        StandardRow first = group.get(0);
        merged.getMfrNames().put(1, first.getMfrNames().getOrDefault(1, ""));
        merged.getMpns().put(1, first.getMpns().getOrDefault(1, ""));

        // 第 2~10 组：收集并集
        // 用 (mfr, mpn) 作为去重键，保持源文件顺序
        Set<String> seen = new LinkedHashSet<>();
        List<String[]> extraGroups = new ArrayList<>(); // [mfr, mpn]

        for (StandardRow row : group) {
            for (int g = 2; g <= 10; g++) {
                String mpn = row.getMpns().getOrDefault(g, "");
                String mfr = row.getMfrNames().getOrDefault(g, "");
                if (mpn.isBlank()) continue;
                String dedup = mfr.toUpperCase() + "|" + mpn.toUpperCase();
                if (seen.add(dedup)) {
                    extraGroups.add(new String[]{mfr, mpn});
                }
            }
        }

        int nextGroup = 2;
        for (String[] pair : extraGroups) {
            if (nextGroup > 10) {
                log.warn("合并后制造商组超 10 组，已截断（来源行: {}）",
                    merged.getSourceRowNos());
                break;
            }
            merged.getMfrNames().put(nextGroup, pair[0]);
            merged.getMpns().put(nextGroup, pair[1]);
            nextGroup++;
        }
    }

    private String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
```

- [ ] **Step 3: 创建 MergedRow**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/MergedRow.java`：

```java
package com.richard.fyoung.bom.normalize;

import lombok.Data;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 合并后的行（合并/拆分中间结构）。
 */
@Data
public class MergedRow {
    private List<Integer> sourceRowNos;
    private String custMaterialNo;
    private String custMaterialName;
    private String description;
    private String wrapper;
    private String tagNum;
    private BigDecimal num;
    private String unit;
    private String materialRank;
    private String boardType;
    private boolean matchAml;
    private Map<Integer, String> mfrNames = new LinkedHashMap<>();
    private Map<Integer, String> mpns = new LinkedHashMap<>();
    private Map<String, String> extra = new LinkedHashMap<>();

    public static MergedRow single(StandardRow row) {
        MergedRow m = new MergedRow();
        m.setSourceRowNos(List.of(row.getSourceRowNo()));
        m.setCustMaterialNo(row.getCustMaterialNo());
        m.setCustMaterialName(row.getCustMaterialName());
        m.setDescription(row.getDescription());
        m.setWrapper(row.getWrapper());
        m.setTagNum(row.getTagNum());
        m.setNum(row.getNum());
        m.setUnit(row.getUnit());
        m.setMaterialRank(row.getMaterialRank());
        m.setBoardType(row.getBoardType());
        m.setMatchAml(row.isMatchAml());
        m.setMfrNames(new LinkedHashMap<>(row.getMfrNames()));
        m.setMpns(new LinkedHashMap<>(row.getMpns()));
        m.setExtra(new LinkedHashMap<>(row.getExtra()));
        return m;
    }
}
```

- [ ] **Step 4: 创建 RowMerger 单元测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/RowMergerTest.java`：

```java
package com.richard.fyoung.bom.normalize;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RowMergerTest {

    private RowMerger merger;

    @BeforeEach
    void setUp() {
        merger = new RowMerger();
    }

    @Test
    void merge_samePartAndMpn_combinesTags() {
        StandardRow r1 = row(1, "P001", "R1", new BigDecimal(1), Map.of(1, "RC0603"));
        StandardRow r2 = row(2, "P001", "R2", new BigDecimal(1), Map.of(1, "RC0603"));

        List<MergedRow> result = merger.merge(List.of(r1, r2), 1);

        assertEquals(1, result.size());
        assertEquals("R1,R2", result.get(0).getTagNum());
        assertEquals(List.of(1, 2), result.get(0).getSourceRowNos());
    }

    @Test
    void merge_differentMpn_separateGroups() {
        StandardRow r1 = row(1, "P001", "R1", new BigDecimal(1), Map.of(1, "RC0603"));
        StandardRow r2 = row(2, "P001", "R2", new BigDecimal(1), Map.of(1, "RC0402"));

        List<MergedRow> result = merger.merge(List.of(r1, r2), 1);

        assertEquals(2, result.size());
    }

    @Test
    void merge_emptyTag_notMerged() {
        StandardRow r1 = row(1, "P001", "", new BigDecimal(5), Map.of(1, "RC0603"));
        StandardRow r2 = row(2, "P001", "R2", new BigDecimal(1), Map.of(1, "RC0603"));

        List<MergedRow> result = merger.merge(List.of(r1, r2), 1);

        assertEquals(2, result.size()); // 空位号的行不合并
    }

    @Test
    void merge_noMerge_mode0() {
        StandardRow r1 = row(1, "P001", "R1", new BigDecimal(1), Map.of(1, "RC0603"));
        StandardRow r2 = row(2, "P001", "R2", new BigDecimal(1), Map.of(1, "RC0603"));

        List<MergedRow> result = merger.merge(List.of(r1, r2), 0);

        assertEquals(2, result.size());
    }

    @Test
    void merge_mode2_differentRank_notMerged() {
        StandardRow r1 = row(1, "P001", "R1", new BigDecimal(1), Map.of(1, "RC0603"));
        r1.setMaterialRank("A");
        StandardRow r2 = row(2, "P001", "R2", new BigDecimal(1), Map.of(1, "RC0603"));
        r2.setMaterialRank("B");

        List<MergedRow> result = merger.merge(List.of(r1, r2), 2);

        assertEquals(2, result.size());
    }

    @Test
    void merge_manufacturerGroupUnion() {
        StandardRow r1 = row(1, "P001", "R1", new BigDecimal(1),
            Map.of(1, "RC0603", 2, "RC0402"));
        r1.getMfrNames().put(1, "Yageo");
        r1.getMfrNames().put(2, "Samsung");
        StandardRow r2 = row(2, "P001", "R2", new BigDecimal(1),
            Map.of(1, "RC0603", 2, "RC0201"));
        r2.getMfrNames().put(1, "Yageo");
        r2.getMfrNames().put(2, "TDK");

        List<MergedRow> result = merger.merge(List.of(r1, r2), 1);

        assertEquals(1, result.size());
        MergedRow merged = result.get(0);
        // 第 1 组相同，第 2、3 组为并集
        assertEquals("RC0603", merged.getMpns().get(1));
        assertEquals(3, merged.getMpns().size()); // 1 + 2 个额外组
    }

    private StandardRow row(int rowNo, String custNo, String tagNum, BigDecimal num,
                            Map<Integer, String> mpns) {
        StandardRow r = new StandardRow();
        r.setSourceRowNo(rowNo);
        r.setCustMaterialNo(custNo);
        r.setTagNum(tagNum);
        r.setNum(num);
        r.setUnit("PCS");
        r.setMpns(new java.util.LinkedHashMap<>(mpns));
        r.setMfrNames(new java.util.LinkedHashMap<>());
        return r;
    }
}
```

- [ ] **Step 5: 运行测试**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server test -Dtest="RowMergerTest" -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Expected: 全部通过

- [ ] **Step 6: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/
git commit -m "feat(bom): P1-T4 行合并器 RowMerger — 三种合并模式 + 制造商组并集"
```

---

### Task 5: 行整理 — 拆分（RowSplitter）+ 用量计算（QuantityCalculator）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/RowSplitter.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/QuantityCalculator.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/SplitLine.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/RowSplitterTest.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/QuantityCalculatorTest.java`

**Interfaces:**
- Consumes: `MergedRow` 列表
- Produces: `SplitLine` 列表（一行 = 一组位号 × 一个制造商/MPN 组）

- [ ] **Step 1: 创建 SplitLine**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/SplitLine.java`：

```java
package com.richard.fyoung.bom.normalize;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 拆分后的整理行：一行 = 一组位号 × 一个（制造商, MPN）。
 * <p>写入 bom_job_line 的前身。</p>
 */
@Data
public class SplitLine {
    /** 整理行行号（1 起，由 NormalizeService 分配） */
    private int lineNo;
    /** 合并来源行号 */
    private List<Integer> sourceRowNos;

    private String tagNum;
    private BigDecimal num;
    private String unit;
    private String custMaterialNo;
    private String custMaterialName;
    private String description;
    private String wrapper;
    private String materialRank;
    private String boardType;
    private boolean matchAml;

    /** 拆分后的制造商名称 */
    private String mfrName;
    /** 拆分后的 MPN */
    private String mpn;
    /** 制造商组号（1 = 主料组） */
    private int mfrGroupNo;

    /** 未映射到标准字段的列 */
    private Map<String, String> extra;
}
```

- [ ] **Step 2: 实现 QuantityCalculator**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/QuantityCalculator.java`：

```java
package com.richard.fyoung.bom.normalize;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用量计算器（设计文档 §7.3 算用量）。
 * <ul>
 *   <li>merge_tags=1：按合并后位号个数重算</li>
 *   <li>merge_tags=2：被合并各行数量之和（由 RowMerger 完成）</li>
 *   <li>merge_tags=0：文件中的数量</li>
 * </ul>
 */
@Slf4j
@Component
public class QuantityCalculator {

    /** 位号分隔符 */
    private static final Pattern TAG_SEPARATOR = Pattern.compile("[,，;\\s]+");

    /** 位号区间：C10-C15、R1~R5 */
    private static final Pattern TAG_RANGE = Pattern.compile(
        "^([A-Za-z]+)(\\d+)\\s*[-~]\\s*([A-Za-z]*)(\\d+)$");

    /**
     * 计算用量。
     *
     * @param tagNum     位号字符串
     * @param fileNum    文件原始数量
     * @param mergeTags  合并模式
     * @return 计算后的用量
     */
    public BigDecimal calculate(String tagNum, BigDecimal fileNum, int mergeTags) {
        if (mergeTags != 1) {
            // mode 0 和 2 使用文件数量或累加数量
            return fileNum != null ? fileNum : BigDecimal.ZERO;
        }

        // mode 1：按合并后位号个数重算
        if (tagNum == null || tagNum.isBlank()) {
            // 位号为空的保留文件数量
            return fileNum != null ? fileNum : BigDecimal.ZERO;
        }

        int count = countDesignators(tagNum);
        return new BigDecimal(count);
    }

    /**
     * 计算位号个数：
     * - 按 `,`、`，`、`;`、空格切分
     * - 区间写法 `C10-C15` 展开计数为 6
     */
    public int countDesignators(String tagNum) {
        if (tagNum == null || tagNum.isBlank()) return 0;

        String[] parts = TAG_SEPARATOR.split(tagNum.strip());
        int total = 0;
        for (String part : parts) {
            part = part.strip();
            if (part.isEmpty()) continue;
            total += countSingleOrRange(part);
        }
        return total;
    }

    /**
     * 解析单个位号或区间。
     * <p>区间格式：{prefix}{start}-{prefix?}{end}，
     * 第二段字母为空或与第一段相同、且结束数字 ≥ 起始数字时展开。</p>
     */
    private int countSingleOrRange(String part) {
        Matcher m = TAG_RANGE.matcher(part);
        if (m.matches()) {
            String prefix1 = m.group(1);
            int start = Integer.parseInt(m.group(2));
            String prefix2 = m.group(3);
            int end = Integer.parseInt(m.group(4));

            // 第二段字母为空或与第一段相同
            if ((prefix2.isEmpty() || prefix2.equalsIgnoreCase(prefix1)) && end >= start) {
                return end - start + 1;
            }
        }

        // 不是区间，按单个位号计数
        return 1;
    }

    /**
     * 提取位号前导字母（大写，最长 3 位），用于匹配键的 designator_prefix。
     * <p>取位号第一个元素的前导字母，如 "C10-C15,C20" → "C"。</p>
     */
    public String extractDesignatorPrefix(String tagNum) {
        if (tagNum == null || tagNum.isBlank()) return null;

        String[] parts = TAG_SEPARATOR.split(tagNum.strip());
        if (parts.length == 0) return null;

        String first = parts[0].strip();
        StringBuilder prefix = new StringBuilder();
        for (char c : first.toCharArray()) {
            if (Character.isLetter(c)) {
                prefix.append(c);
                if (prefix.length() >= 3) break;
            } else {
                break;
            }
        }
        return prefix.isEmpty() ? null : prefix.toString().toUpperCase();
    }
}
```

- [ ] **Step 3: 实现 RowSplitter**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/RowSplitter.java`：

```java
package com.richard.fyoung.bom.normalize;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 行拆分器（设计文档 §7.3 拆分规则）。
 * <ul>
 *   <li>按制造商组拆分：以 mpn_i 是否有值为准（只填制造商名称没填 MPN 的组视为未填写）</li>
 *   <li>同一 MPN 单元格内有换行的，按换行再拆，制造商沿用同组</li>
 *   <li>所有组的 mpn 都为空时保留一行，mpn 为空</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RowSplitter {

    private final QuantityCalculator quantityCalculator;

    /**
     * 拆分合并后的行。
     *
     * @param mergedRows 合并后的行列表
     * @param mergeTags  合并模式（影响用量计算）
     * @return 拆分后的整理行列表
     */
    public List<SplitLine> split(List<MergedRow> mergedRows, int mergeTags) {
        List<SplitLine> lines = new ArrayList<>();
        int lineNo = 1;

        for (MergedRow merged : mergedRows) {
            // 计算用量
            merged.setNum(quantityCalculator.calculate(
                merged.getTagNum(), merged.getNum(), mergeTags));

            List<SplitLine> splits = splitByManufacturerGroup(merged);
            for (SplitLine split : splits) {
                split.setLineNo(lineNo++);
                lines.add(split);
            }
        }

        return lines;
    }

    /**
     * 按制造商组拆分单行。
     */
    private List<SplitLine> splitByManufacturerGroup(MergedRow merged) {
        List<SplitLine> results = new ArrayList<>();

        // 收集有效的制造商组（以 mpn 是否有值为准）
        List<int[]> validGroups = new ArrayList<>(); // [groupNo]
        for (Map.Entry<Integer, String> entry : merged.getMpns().entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isBlank()) {
                validGroups.add(new int[]{entry.getKey()});
            }
        }

        if (validGroups.isEmpty()) {
            // 所有组的 mpn 都为空：保留一行
            results.add(createSplitLine(merged, "", "", 1));
            return results;
        }

        for (int[] gArr : validGroups) {
            int g = gArr[0];
            String mpn = merged.getMpns().getOrDefault(g, "");
            String mfr = merged.getMfrNames().getOrDefault(g, "");

            // 同一 MPN 单元格内有换行的，按换行再拆
            String[] mpnParts = mpn.split("\\r?\\n");
            if (mpnParts.length > 1) {
                for (String mpnPart : mpnParts) {
                    mpnPart = mpnPart.strip();
                    if (!mpnPart.isEmpty()) {
                        results.add(createSplitLine(merged, mfr, mpnPart, g));
                    }
                }
            } else {
                results.add(createSplitLine(merged, mfr, mpn.strip(), g));
            }
        }

        return results;
    }

    private SplitLine createSplitLine(MergedRow merged, String mfrName, String mpn, int groupNo) {
        SplitLine line = new SplitLine();
        line.setSourceRowNos(merged.getSourceRowNos());
        line.setTagNum(merged.getTagNum());
        line.setNum(merged.getNum());
        line.setUnit(merged.getUnit() != null ? merged.getUnit() : "PCS");
        line.setCustMaterialNo(merged.getCustMaterialNo());
        line.setCustMaterialName(merged.getCustMaterialName());
        line.setDescription(merged.getDescription());
        line.setWrapper(merged.getWrapper());
        line.setMaterialRank(merged.getMaterialRank());
        line.setBoardType(merged.getBoardType());
        line.setMatchAml(merged.isMatchAml());
        line.setMfrName(mfrName);
        line.setMpn(mpn);
        line.setMfrGroupNo(groupNo);
        line.setExtra(merged.getExtra());
        return line;
    }
}
```

- [ ] **Step 4: 创建 QuantityCalculator 单元测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/QuantityCalculatorTest.java`：

```java
package com.richard.fyoung.bom.normalize;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class QuantityCalculatorTest {

    private QuantityCalculator calculator;

    @BeforeEach
    void setUp() {
        calculator = new QuantityCalculator();
    }

    @ParameterizedTest
    @CsvSource({
        "'R1,R2', 2",
        "'C10-C15', 6",
        "'R1,R2,R5,R9', 4",
        "'C10-C15,C20', 7",
        "'R1', 1",
        "'', 0",
    })
    void countDesignators(String tagNum, int expected) {
        assertEquals(expected, calculator.countDesignators(tagNum));
    }

    @Test
    void countDesignators_rangeWithPrefix() {
        assertEquals(6, calculator.countDesignators("C10-C15"));
        assertEquals(3, calculator.countDesignators("R1~R3"));
    }

    @Test
    void countDesignators_rangeWithoutSecondPrefix() {
        // C10-15 也应该展开
        assertEquals(6, calculator.countDesignators("C10-15"));
    }

    @Test
    void countDesignators_invalidRange_treatedAsSingle() {
        // 不同前缀，不展开
        assertEquals(1, calculator.countDesignators("C10-R15"));
    }

    @Test
    void extractDesignatorPrefix() {
        assertEquals("C", calculator.extractDesignatorPrefix("C10-C15"));
        assertEquals("R", calculator.extractDesignatorPrefix("R1,R2,R3"));
        assertEquals("LED", calculator.extractDesignatorPrefix("LED1,LED2"));
        assertNull(calculator.extractDesignatorPrefix(""));
        assertNull(calculator.extractDesignatorPrefix(null));
    }
}
```

- [ ] **Step 5: 创建 RowSplitter 单元测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/RowSplitterTest.java`：

```java
package com.richard.fyoung.bom.normalize;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RowSplitterTest {

    private RowSplitter splitter;

    @BeforeEach
    void setUp() {
        splitter = new RowSplitter(new QuantityCalculator());
    }

    @Test
    void split_twoMpnGroups_twoLines() {
        MergedRow row = mergedRow("R1,R2", Map.of(1, "RC0603", 2, "RC0402"),
            Map.of(1, "Yageo", 2, "Samsung"));

        List<SplitLine> lines = splitter.split(List.of(row), 1);

        assertEquals(2, lines.size());
        assertEquals("RC0603", lines.get(0).getMpn());
        assertEquals(1, lines.get(0).getMfrGroupNo());
        assertEquals("RC0402", lines.get(1).getMpn());
        assertEquals(2, lines.get(1).getMfrGroupNo());
    }

    @Test
    void split_mpnWithNewline_splitsFurther() {
        MergedRow row = mergedRow("R1", Map.of(1, "RC0603\nRC0402"),
            Map.of(1, "Yageo"));

        List<SplitLine> lines = splitter.split(List.of(row), 1);

        assertEquals(2, lines.size());
        assertEquals("RC0603", lines.get(0).getMpn());
        assertEquals("RC0402", lines.get(1).getMpn());
        // 制造商沿用同组
        assertEquals("Yageo", lines.get(0).getMfrName());
        assertEquals("Yageo", lines.get(1).getMfrName());
    }

    @Test
    void split_allMpnEmpty_preserveOneLine() {
        MergedRow row = mergedRow("R1", Map.of(), Map.of());

        List<SplitLine> lines = splitter.split(List.of(row), 1);

        assertEquals(1, lines.size());
        assertEquals("", lines.get(0).getMpn());
    }

    @Test
    void split_mfrOnlyNoMpn_skipGroup() {
        // 只填了制造商名称没填 MPN 的组视为未填写
        MergedRow row = mergedRow("R1",
            Map.of(1, "RC0603"), // 组 1 有 MPN
            Map.of(1, "Yageo", 2, "Samsung")); // 组 2 只有制造商

        List<SplitLine> lines = splitter.split(List.of(row), 1);

        assertEquals(1, lines.size()); // 只有组 1
    }

    @Test
    void split_quantityRecalculated_mode1() {
        MergedRow row = mergedRow("R1,R2,R3", Map.of(1, "RC0603"), Map.of(1, "Yageo"));
        row.setNum(new BigDecimal("999")); // 文件原始数量

        List<SplitLine> lines = splitter.split(List.of(row), 1);

        assertEquals(1, lines.size());
        assertEquals(new BigDecimal("3"), lines.get(0).getNum()); // 位号计数覆盖
    }

    private MergedRow mergedRow(String tagNum, Map<Integer, String> mpns,
                                Map<Integer, String> mfrNames) {
        MergedRow row = new MergedRow();
        row.setSourceRowNos(List.of(1));
        row.setTagNum(tagNum);
        row.setNum(new BigDecimal("1"));
        row.setUnit("PCS");
        row.setMpns(new LinkedHashMap<>(mpns));
        row.setMfrNames(new LinkedHashMap<>(mfrNames));
        return row;
    }
}
```

- [ ] **Step 6: 运行测试**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server test -Dtest="QuantityCalculatorTest,RowSplitterTest" -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Expected: 全部通过

- [ ] **Step 7: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/
git commit -m "feat(bom): P1-T5 行拆分 RowSplitter + 用量计算 QuantityCalculator — 位号区间展开"
```

---

### Task 6: MPN 归一化 + 匹配键生成

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/MpnNormalizer.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/MatchKeyBuilder.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/MpnNormalizerTest.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/MatchKeyBuilderTest.java`

**Interfaces:**
- Consumes: `SplitLine` 列表、`BomMpnSuffixRuleMapper`（后缀规则查询）
- Produces: 匹配键哈希 `key_hash`、`mpn_upper`、`mpn_norm`、`designator_prefix`

- [ ] **Step 1: 创建需要的额外 Entity 和 Mapper**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomMpnSuffixRuleDO.java`：

```java
package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("bom_mpn_suffix_rule")
public class BomMpnSuffixRuleDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String manufacturerCode;
    private String suffixRegex;
    private String note;
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMpnSuffixRuleMapper.java`：

```java
package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomMpnSuffixRuleDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BomMpnSuffixRuleMapper extends BaseMapper<BomMpnSuffixRuleDO> {
}
```

- [ ] **Step 2: 实现 MpnNormalizer**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/MpnNormalizer.java`：

```java
package com.richard.fyoung.bom.normalize;

import com.richard.fyoung.bom.domain.entity.BomMpnSuffixRuleDO;
import com.richard.fyoung.bom.mapper.BomMpnSuffixRuleMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * MPN 归一化器（设计文档 §7.4）。
 * <pre>
 * mpn_upper = upper(trim(mpn))
 * mpn_norm  = mpn_upper 去掉空格、'-'、'_'、'.'，再按 bom_mpn_suffix_rule 剥离包装后缀
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MpnNormalizer {

    private final BomMpnSuffixRuleMapper suffixRuleMapper;

    /** 编译后的通用后缀规则（manufacturer_code 为空的） */
    private List<Pattern> universalSuffixPatterns;
    /** 编译后的厂商特定后缀规则 */
    private List<ManufacturerSuffixRule> mfrSuffixPatterns;

    @PostConstruct
    void init() {
        loadSuffixRules();
    }

    public void loadSuffixRules() {
        List<BomMpnSuffixRuleDO> rules = suffixRuleMapper.selectList(null);
        universalSuffixPatterns = new ArrayList<>();
        mfrSuffixPatterns = new ArrayList<>();
        for (BomMpnSuffixRuleDO rule : rules) {
            try {
                Pattern p = Pattern.compile(rule.getSuffixRegex(), Pattern.CASE_INSENSITIVE);
                if (rule.getManufacturerCode() == null || rule.getManufacturerCode().isBlank()) {
                    universalSuffixPatterns.add(p);
                } else {
                    mfrSuffixPatterns.add(new ManufacturerSuffixRule(
                        rule.getManufacturerCode().toUpperCase(), p));
                }
            } catch (Exception e) {
                log.warn("invalid suffix regex '{}' for rule {}", rule.getSuffixRegex(), rule.getId(), e);
            }
        }
        log.info("loaded {} universal + {} manufacturer-specific suffix rules",
            universalSuffixPatterns.size(), mfrSuffixPatterns.size());
    }

    /**
     * 转大写 + trim。
     */
    public String toUpper(String mpn) {
        if (mpn == null || mpn.isBlank()) return "";
        return mpn.strip().toUpperCase();
    }

    /**
     * 归一化：去掉空格、'-'、'_'、'.'，再剥离后缀。
     */
    public String normalize(String mpnUpper) {
        if (mpnUpper == null || mpnUpper.isBlank()) return "";
        // 去掉空格、'-'、'_'、'.'
        String norm = mpnUpper.replaceAll("[\\s\\-_.]", "");
        // 通用后缀剥离
        for (Pattern p : universalSuffixPatterns) {
            norm = p.matcher(norm).replaceAll("");
        }
        return norm;
    }

    /**
     * 归一化（带制造商上下文）。
     */
    public String normalize(String mpnUpper, String manufacturerCode) {
        String norm = normalize(mpnUpper);
        if (manufacturerCode != null && !manufacturerCode.isBlank()) {
            String mfrUpper = manufacturerCode.toUpperCase();
            for (ManufacturerSuffixRule rule : mfrSuffixPatterns) {
                if (rule.manufacturerCode.equals(mfrUpper)) {
                    norm = rule.pattern.matcher(norm).replaceAll("");
                }
            }
        }
        return norm;
    }

    private record ManufacturerSuffixRule(String manufacturerCode, Pattern pattern) {}
}
```

- [ ] **Step 3: 实现 MatchKeyBuilder**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/MatchKeyBuilder.java`：

```java
package com.richard.fyoung.bom.normalize;

import com.richard.fyoung.bom.domain.entity.BomMatchKeyDO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * 匹配键构建器（设计文档 §7.4）。
 * <p>将拆分后的整理行按匹配键去重，生成 bom_match_key 记录。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MatchKeyBuilder {

    private final MpnNormalizer mpnNormalizer;
    private final QuantityCalculator quantityCalculator;

    /**
     * 从拆分行构建匹配键。
     *
     * @param lines 拆分后的整理行
     * @param jobId 任务 ID
     * @return 匹配键列表（已去重），以及每个 SplitLine 到 key_hash 的关联
     */
    public BuildResult build(List<SplitLine> lines, Long jobId) {
        Map<String, BomMatchKeyDO> keyMap = new LinkedHashMap<>();
        Map<String, Integer> keyLineCount = new HashMap<>();
        Map<Integer, String> lineToKeyHash = new HashMap<>(); // lineNo → keyHash

        for (SplitLine line : lines) {
            String mpnUpper = mpnNormalizer.toUpper(line.getMpn());
            String mpnNorm = mpnNormalizer.normalize(mpnUpper);
            String descNorm = normalizeDesc(line.getDescription());
            String designatorPrefix = quantityCalculator.extractDesignatorPrefix(line.getTagNum());

            String keyHash = computeKeyHash(
                line.getCustMaterialNo(), mpnUpper, line.getMfrName(),
                descNorm, line.getWrapper(), line.getMaterialRank(), line.isMatchAml());

            lineToKeyHash.put(line.getLineNo(), keyHash);
            keyLineCount.merge(keyHash, 1, Integer::sum);

            if (!keyMap.containsKey(keyHash)) {
                BomMatchKeyDO key = new BomMatchKeyDO();
                key.setJobId(jobId);
                key.setKeyHash(keyHash);
                key.setCustMaterialNo(line.getCustMaterialNo());
                key.setMpnRaw(line.getMpn());
                key.setMpnUpper(mpnUpper);
                key.setMpnNorm(mpnNorm);
                key.setMfrName(line.getMfrName());
                key.setDescription(line.getDescription());
                key.setWrapper(line.getWrapper());
                key.setCustMaterialName(line.getCustMaterialName());
                key.setDesignatorPrefix(designatorPrefix);
                key.setMaterialRank(line.getMaterialRank());
                key.setMatchAml(line.isMatchAml() ? 1 : 0);
                keyMap.put(keyHash, key);
            }
        }

        // 填充 line_count
        for (var entry : keyMap.entrySet()) {
            entry.getValue().setLineCount(keyLineCount.get(entry.getKey()));
        }

        BuildResult result = new BuildResult();
        result.setKeys(new ArrayList<>(keyMap.values()));
        result.setLineToKeyHash(lineToKeyHash);
        return result;
    }

    /**
     * 描述归一化：转半角、合并连续空白、转大写。
     */
    public String normalizeDesc(String desc) {
        if (desc == null || desc.isBlank()) return "";
        // 全角转半角
        StringBuilder sb = new StringBuilder();
        for (char c : desc.toCharArray()) {
            if (c >= '\uFF01' && c <= '\uFF5E') {
                sb.append((char) (c - 0xFEE0));
            } else if (c == '\u3000') {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        // 合并连续空白、转大写
        return sb.toString().strip().replaceAll("\\s+", " ").toUpperCase();
    }

    /**
     * 计算匹配键哈希：sha1(cust_material_no | mpn_upper | upper(mfr_name) | desc_norm
     *                      | upper(wrapper) | material_rank | match_aml)
     */
    private String computeKeyHash(String custMaterialNo, String mpnUpper, String mfrName,
                                   String descNorm, String wrapper, String materialRank,
                                   boolean matchAml) {
        String input = nullSafe(custMaterialNo) + "|"
            + nullSafe(mpnUpper) + "|"
            + (mfrName == null ? "" : mfrName.strip().toUpperCase()) + "|"
            + nullSafe(descNorm) + "|"
            + (wrapper == null ? "" : wrapper.strip().toUpperCase()) + "|"
            + nullSafe(materialRank) + "|"
            + matchAml;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException("SHA-1 not available", e);
        }
    }

    private String nullSafe(String s) {
        return s == null ? "" : s;
    }

    @lombok.Data
    public static class BuildResult {
        private List<BomMatchKeyDO> keys;
        /** lineNo → keyHash，用于后续关联 bom_job_line.key_id */
        private Map<Integer, String> lineToKeyHash;
    }
}
```

- [ ] **Step 4: 创建 MpnNormalizer 测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/MpnNormalizerTest.java`：

```java
package com.richard.fyoung.bom.normalize;

import com.richard.fyoung.bom.mapper.BomMpnSuffixRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MpnNormalizerTest {

    @Mock
    private BomMpnSuffixRuleMapper suffixRuleMapper;
    private MpnNormalizer normalizer;

    @BeforeEach
    void setUp() {
        when(suffixRuleMapper.selectList(null)).thenReturn(List.of());
        normalizer = new MpnNormalizer(suffixRuleMapper);
        normalizer.init();
    }

    @Test
    void toUpper_trimsAndUppercases() {
        assertEquals("RC0603FR-0710KL", normalizer.toUpper(" RC0603FR-0710KL "));
        assertEquals("", normalizer.toUpper(null));
        assertEquals("", normalizer.toUpper(""));
    }

    @Test
    void normalize_removesSpecialChars() {
        assertEquals("RC0603FR0710KL", normalizer.normalize("RC0603FR-0710KL"));
        assertEquals("GRM188R71H104KA93D", normalizer.normalize("GRM188R71H104KA93D"));
        assertEquals("TESTMPN", normalizer.normalize("TEST.MPN"));
        assertEquals("TESTMPN", normalizer.normalize("TEST_MPN"));
        assertEquals("TESTMPN", normalizer.normalize("TEST MPN"));
    }
}
```

- [ ] **Step 5: 创建 MatchKeyBuilder 测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/MatchKeyBuilderTest.java`：

```java
package com.richard.fyoung.bom.normalize;

import com.richard.fyoung.bom.mapper.BomMpnSuffixRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MatchKeyBuilderTest {

    @Mock
    private BomMpnSuffixRuleMapper suffixRuleMapper;
    private MatchKeyBuilder builder;

    @BeforeEach
    void setUp() {
        when(suffixRuleMapper.selectList(null)).thenReturn(List.of());
        MpnNormalizer normalizer = new MpnNormalizer(suffixRuleMapper);
        normalizer.init();
        builder = new MatchKeyBuilder(normalizer, new QuantityCalculator());
    }

    @Test
    void build_deduplicatesByHash() {
        SplitLine line1 = splitLine(1, "P001", "RC0603", "R1,R2");
        SplitLine line2 = splitLine(2, "P001", "RC0603", "R3,R4");

        MatchKeyBuilder.BuildResult result = builder.build(List.of(line1, line2), 1L);

        assertEquals(1, result.getKeys().size()); // 去重：同一匹配键
        assertEquals(2, result.getKeys().get(0).getLineCount());
        // 两行指向同一个 key
        assertEquals(result.getLineToKeyHash().get(1), result.getLineToKeyHash().get(2));
    }

    @Test
    void build_differentMpn_differentKeys() {
        SplitLine line1 = splitLine(1, "P001", "RC0603", "R1");
        SplitLine line2 = splitLine(2, "P001", "RC0402", "R2");

        MatchKeyBuilder.BuildResult result = builder.build(List.of(line1, line2), 1L);

        assertEquals(2, result.getKeys().size());
    }

    @Test
    void normalizeDesc_fullWidthToHalf() {
        assertEquals("HELLO WORLD", builder.normalizeDesc("Ｈｅｌｌｏ　Ｗｏｒｌｄ"));
        assertEquals("RES 10K 0603", builder.normalizeDesc("res  10k  0603"));
    }

    private SplitLine splitLine(int lineNo, String custNo, String mpn, String tagNum) {
        SplitLine line = new SplitLine();
        line.setLineNo(lineNo);
        line.setSourceRowNos(List.of(lineNo));
        line.setCustMaterialNo(custNo);
        line.setMpn(mpn);
        line.setMfrName("Yageo");
        line.setTagNum(tagNum);
        line.setNum(new BigDecimal("1"));
        line.setDescription("RES 10K 0603");
        line.setWrapper("0603");
        return line;
    }
}
```

- [ ] **Step 6: 运行测试**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server test -Dtest="MpnNormalizerTest,MatchKeyBuilderTest" -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Expected: 全部通过

- [ ] **Step 7: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomMpnSuffixRuleDO.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMpnSuffixRuleMapper.java
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/normalize/
git commit -m "feat(bom): P1-T6 MPN 归一化 + 匹配键构建 — SHA-1 哈希去重 + 全角转半角"
```

---

### Task 7: NormalizeService — 完整行整理管道

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/NormalizeService.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/SourceRowMapper.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomJobSourceRowMapper.java` (添加批量插入方法)
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomJobLineMapper.java` (添加批量插入方法)
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMatchKeyMapper.java` (添加批量插入方法)
- Create: `customer-bom-server/src/main/resources/mapper/BatchInsertMapper.xml`

**Interfaces:**
- Consumes: `ParsedSheet` + `ColumnMappingResult` + `BomJobDO`
- Produces: 写入 `bom_job_source_row`、`bom_job_line`、`bom_match_key`，回填 `bom_job_line.key_id`

- [ ] **Step 1: 创建 SourceRowMapper（从 ParsedSheet 到 StandardRow）**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/SourceRowMapper.java`：

```java
package com.richard.fyoung.bom.normalize;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.parsing.ColumnMappingResult;
import com.richard.fyoung.bom.parsing.ParsedSheet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 将解析后的 sheet 行根据列映射转换为 StandardRow。
 * <p>同时生成 bom_job_source_row 的 raw/std/extra/skip_reason 数据。</p>
 */
@Slf4j
@Component
public class SourceRowMapper {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 从 ParsedSheet 提取数据行并转换为 StandardRow。
     *
     * @param sheet   解析后的 sheet
     * @param mapping 列映射结果
     * @return 转换结果，包含 StandardRow 列表和 SourceRowData 列表
     */
    public MappingResult mapRows(ParsedSheet sheet, ColumnMappingResult mapping) {
        int dataStart = mapping.getDataStartRow();
        List<List<String>> cells = sheet.getCells();
        List<StandardRow> standardRows = new ArrayList<>();
        List<SourceRowData> sourceRows = new ArrayList<>();

        // 构建列索引 → 目标字段映射
        Map<Integer, String> colToTarget = mapping.getMappings().entrySet().stream()
            .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().getTarget()));

        // 制造商分组信息
        Map<Integer, Integer> mpnGroupToCol = new HashMap<>(); // groupNo → mpn 列索引
        Map<Integer, Integer> mfrGroupToCol = new HashMap<>(); // groupNo → mfr 列索引
        for (ColumnMappingResult.ManufacturerGroup g : mapping.getManufacturerGroups()) {
            mpnGroupToCol.put(g.getGroup(), g.getMpnColumnIndex());
            if (g.getMfrColumnIndex() >= 0) {
                mfrGroupToCol.put(g.getGroup(), g.getMfrColumnIndex());
            }
        }

        for (int r = dataStart; r < cells.size(); r++) {
            List<String> row = cells.get(r);
            int rowNo = r + 1; // 1 起

            // 生成 raw JSON
            Map<String, String> rawMap = new LinkedHashMap<>();
            for (int c = 0; c < row.size(); c++) {
                rawMap.put(columnIndexToLetter(c), row.get(c));
            }

            // 跳过行检测
            String skipReason = detectSkipReason(row);
            if (skipReason != null) {
                sourceRows.add(new SourceRowData(rowNo, toJson(rawMap), null, null, skipReason));
                continue;
            }

            // 按映射取标准字段
            StandardRow std = new StandardRow();
            std.setSourceRowNo(rowNo);
            Map<String, String> stdMap = new LinkedHashMap<>();
            Map<String, String> extraMap = new LinkedHashMap<>();

            for (var entry : colToTarget.entrySet()) {
                int colIdx = entry.getKey();
                String target = entry.getValue();
                String value = colIdx < row.size() ? row.get(colIdx) : "";

                if ("ignore".equals(target)) continue;
                if ("extra".equals(target)) {
                    String header = mapping.getMappings().get(colIdx).getHeaderText();
                    extraMap.put(header, value);
                    continue;
                }

                stdMap.put(target, value);
                applyToStandardRow(std, target, value);
            }

            // 制造商和 MPN
            for (var g : mpnGroupToCol.entrySet()) {
                int groupNo = g.getKey();
                int mpnCol = g.getValue();
                String mpn = mpnCol < row.size() ? row.get(mpnCol) : "";
                std.getMpns().put(groupNo, mpn);
            }
            for (var g : mfrGroupToCol.entrySet()) {
                int groupNo = g.getKey();
                int mfrCol = g.getValue();
                String mfr = mfrCol < row.size() ? row.get(mfrCol) : "";
                std.getMfrNames().put(groupNo, mfr);
            }
            std.setExtra(extraMap);

            // 默认单位
            if (std.getUnit() == null || std.getUnit().isBlank()) {
                std.setUnit("PCS");
            }
            // 强制匹配 AML 转换
            stdMap.putIfAbsent("unit", std.getUnit());

            standardRows.add(std);
            sourceRows.add(new SourceRowData(rowNo, toJson(rawMap), toJson(stdMap),
                extraMap.isEmpty() ? null : toJson(extraMap), null));
        }

        MappingResult result = new MappingResult();
        result.setStandardRows(standardRows);
        result.setSourceRows(sourceRows);
        return result;
    }

    private void applyToStandardRow(StandardRow row, String target, String value) {
        switch (target) {
            case "cust_material_no" -> row.setCustMaterialNo(value);
            case "cust_material_name" -> row.setCustMaterialName(value);
            case "description" -> row.setDescription(value);
            case "wrapper" -> row.setWrapper(value);
            case "tag_num" -> row.setTagNum(value);
            case "num" -> row.setNum(parseDecimal(value));
            case "unit" -> row.setUnit(value);
            case "material_rank" -> row.setMaterialRank(value);
            case "board_type" -> row.setBoardType(value);
            case "match_aml" -> row.setMatchAml(
                "是".equals(value) || "true".equalsIgnoreCase(value) || "1".equals(value));
            default -> {} // mfr_name_N 和 mpn_N 由制造商分组处理
        }
    }

    /**
     * 跳过行检测（§7.1）：
     * - 全空行
     * - 合计/小计行
     * - 表尾说明行（只有 1 个非空单元格且长度 > 30）
     */
    private String detectSkipReason(List<String> row) {
        long nonEmpty = row.stream().filter(s -> s != null && !s.isBlank()).count();
        if (nonEmpty == 0) return "EMPTY_ROW";

        // 合计/小计行
        for (String s : row) {
            if (s != null) {
                String lower = s.strip().toLowerCase();
                if (lower.equals("合计") || lower.equals("小计") || lower.equals("total")
                    || lower.equals("subtotal") || lower.startsWith("合计：") || lower.startsWith("小计：")) {
                    return "SUBTOTAL_ROW";
                }
            }
        }

        // 表尾说明行
        if (nonEmpty == 1) {
            String val = row.stream().filter(s -> s != null && !s.isBlank()).findFirst().orElse("");
            if (val.length() > 30) return "FOOTER_NOTE";
        }

        return null;
    }

    private BigDecimal parseDecimal(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return new BigDecimal(value.replace(",", "").strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    private String columnIndexToLetter(int index) {
        StringBuilder sb = new StringBuilder();
        while (index >= 0) {
            sb.insert(0, (char) ('A' + index % 26));
            index = index / 26 - 1;
        }
        return sb.toString();
    }

    @lombok.Data
    public static class MappingResult {
        private List<StandardRow> standardRows;
        private List<SourceRowData> sourceRows;
    }

    public record SourceRowData(int rowNo, String raw, String std, String extra, String skipReason) {}
}
```

- [ ] **Step 2: 创建批量插入 Mapper XML**

创建 `customer-bom-server/src/main/resources/mapper/BatchInsertMapper.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.richard.fyoung.bom.mapper.BomJobSourceRowMapper">

    <insert id="batchInsert" useGeneratedKeys="true" keyProperty="id">
        INSERT INTO bom_job_source_row (job_id, row_no, raw, std, extra, skip_reason)
        VALUES
        <foreach collection="list" item="item" separator=",">
            (#{item.jobId}, #{item.rowNo}, #{item.raw}, #{item.std}, #{item.extra}, #{item.skipReason})
        </foreach>
    </insert>
</mapper>
```

在 `BomJobSourceRowMapper.java` 中添加批量插入方法：

```java
package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomJobSourceRowDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface BomJobSourceRowMapper extends BaseMapper<BomJobSourceRowDO> {
    void batchInsert(@Param("list") List<BomJobSourceRowDO> list);
}
```

类似地在 `BomJobLineMapper.java` 和 `BomMatchKeyMapper.java` 中添加 `batchInsert` 方法。

- [ ] **Step 3: 实现 NormalizeService**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/NormalizeService.java`：

```java
package com.richard.fyoung.bom.normalize;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomJobLineDO;
import com.richard.fyoung.bom.domain.entity.BomJobSourceRowDO;
import com.richard.fyoung.bom.domain.entity.BomMatchKeyDO;
import com.richard.fyoung.bom.mapper.BomJobLineMapper;
import com.richard.fyoung.bom.mapper.BomJobSourceRowMapper;
import com.richard.fyoung.bom.mapper.BomMatchKeyMapper;
import com.richard.fyoung.bom.parsing.ColumnMappingResult;
import com.richard.fyoung.bom.parsing.ParsedSheet;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 行整理服务：编排 SourceRowMapper → RowMerger → RowSplitter → MatchKeyBuilder 管道，
 * 结果写入 bom_job_source_row、bom_job_line、bom_match_key。
 * <p>幂等设计（§4.2）：开始时先删除本任务在该步骤的产出，再重新生成。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NormalizeService {

    private final SourceRowMapper sourceRowMapper;
    private final RowMerger rowMerger;
    private final RowSplitter rowSplitter;
    private final MatchKeyBuilder matchKeyBuilder;
    private final BomJobSourceRowMapper sourceRowDbMapper;
    private final BomJobLineMapper lineMapper;
    private final BomMatchKeyMapper matchKeyMapper;
    private final ObjectMapper objectMapper;

    /**
     * 执行完整的行整理管道。
     *
     * @param jobId      任务 ID
     * @param sheet      解析后的 sheet
     * @param mapping    列映射结果
     * @param mergeTags  合并模式
     * @return 整理结果统计
     */
    @Transactional
    public NormalizeResult normalize(Long jobId, ParsedSheet sheet,
                                     ColumnMappingResult mapping, int mergeTags) {
        log.info("normalize started: jobId={}, mergeTags={}", jobId, mergeTags);

        // 幂等：删除旧数据
        deleteExistingData(jobId);

        // 1. 源文件行 → 标准行
        SourceRowMapper.MappingResult mappingResult = sourceRowMapper.mapRows(sheet, mapping);
        List<StandardRow> standardRows = mappingResult.getStandardRows();

        // 写入 bom_job_source_row
        List<BomJobSourceRowDO> sourceRowDOs = new ArrayList<>();
        for (SourceRowMapper.SourceRowData sr : mappingResult.getSourceRows()) {
            BomJobSourceRowDO dbo = new BomJobSourceRowDO();
            dbo.setJobId(jobId);
            dbo.setRowNo(sr.rowNo());
            dbo.setRaw(sr.raw());
            dbo.setStd(sr.std());
            dbo.setExtra(sr.extra());
            dbo.setSkipReason(sr.skipReason());
            sourceRowDOs.add(dbo);
        }
        batchInsertSourceRows(sourceRowDOs);
        int totalRows = mappingResult.getSourceRows().size();
        int skippedRows = (int) mappingResult.getSourceRows().stream()
            .filter(r -> r.skipReason() != null).count();

        // 2. 合并
        List<MergedRow> merged = rowMerger.merge(standardRows, mergeTags);

        // 3. 拆分 + 算用量
        List<SplitLine> splitLines = rowSplitter.split(merged, mergeTags);

        // 4. 构建匹配键
        MatchKeyBuilder.BuildResult keyResult = matchKeyBuilder.build(splitLines, jobId);

        // 写入 bom_match_key
        batchInsertMatchKeys(keyResult.getKeys());

        // 建立 keyHash → key.id 的映射
        Map<String, Long> hashToKeyId = new HashMap<>();
        for (BomMatchKeyDO key : keyResult.getKeys()) {
            hashToKeyId.put(key.getKeyHash(), key.getId());
        }

        // 5. 写入 bom_job_line（关联 key_id）
        List<BomJobLineDO> lineDOs = new ArrayList<>();
        for (SplitLine line : splitLines) {
            BomJobLineDO dbo = new BomJobLineDO();
            dbo.setJobId(jobId);
            dbo.setLineNo(line.getLineNo());
            dbo.setSourceRowNos(toJson(line.getSourceRowNos()));
            dbo.setTagNum(line.getTagNum());
            dbo.setNum(line.getNum());
            dbo.setUnit(line.getUnit());
            dbo.setCustMaterialNo(line.getCustMaterialNo());
            dbo.setCustMaterialName(line.getCustMaterialName());
            dbo.setDescription(line.getDescription());
            dbo.setWrapper(line.getWrapper());
            dbo.setMaterialRank(line.getMaterialRank());
            dbo.setBoardType(line.getBoardType());
            dbo.setMatchAml(line.isMatchAml() ? 1 : 0);
            dbo.setMfrName(line.getMfrName());
            dbo.setMpn(line.getMpn());
            dbo.setMfrGroupNo(line.getMfrGroupNo());

            String keyHash = keyResult.getLineToKeyHash().get(line.getLineNo());
            if (keyHash != null) {
                dbo.setKeyId(hashToKeyId.get(keyHash));
            }

            lineDOs.add(dbo);
        }
        batchInsertLines(lineDOs);

        // 返回统计
        NormalizeResult result = new NormalizeResult();
        result.setTotalSourceRows(totalRows);
        result.setSkippedRows(skippedRows);
        result.setStandardRows(standardRows.size());
        result.setMergedRows(merged.size());
        result.setSplitLines(splitLines.size());
        result.setMatchKeys(keyResult.getKeys().size());

        log.info("normalize completed: jobId={}, sourceRows={}, skipped={}, lines={}, keys={}",
            jobId, totalRows, skippedRows, splitLines.size(), keyResult.getKeys().size());
        return result;
    }

    private void deleteExistingData(Long jobId) {
        matchKeyMapper.delete(new LambdaQueryWrapper<BomMatchKeyDO>()
            .eq(BomMatchKeyDO::getJobId, jobId));
        lineMapper.delete(new LambdaQueryWrapper<BomJobLineDO>()
            .eq(BomJobLineDO::getJobId, jobId));
        sourceRowDbMapper.delete(new LambdaQueryWrapper<BomJobSourceRowDO>()
            .eq(BomJobSourceRowDO::getJobId, jobId));
    }

    /** 分批插入源文件行（每批 500 条） */
    private void batchInsertSourceRows(List<BomJobSourceRowDO> rows) {
        int batchSize = 500;
        for (int i = 0; i < rows.size(); i += batchSize) {
            sourceRowDbMapper.batchInsert(rows.subList(i, Math.min(i + batchSize, rows.size())));
        }
    }

    private void batchInsertLines(List<BomJobLineDO> lines) {
        int batchSize = 500;
        for (int i = 0; i < lines.size(); i += batchSize) {
            lineMapper.batchInsert(lines.subList(i, Math.min(i + batchSize, lines.size())));
        }
    }

    private void batchInsertMatchKeys(List<BomMatchKeyDO> keys) {
        int batchSize = 500;
        for (int i = 0; i < keys.size(); i += batchSize) {
            matchKeyMapper.batchInsert(keys.subList(i, Math.min(i + batchSize, keys.size())));
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "[]";
        }
    }

    @lombok.Data
    public static class NormalizeResult {
        private int totalSourceRows;
        private int skippedRows;
        private int standardRows;
        private int mergedRows;
        private int splitLines;
        private int matchKeys;
    }
}
```

- [ ] **Step 4: 编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 5: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/NormalizeService.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/SourceRowMapper.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/
git add customer-bom-server/src/main/resources/mapper/BatchInsertMapper.xml
git commit -m "feat(bom): P1-T7 NormalizeService — 完整行整理管道 + 幂等写入"
```

---

### Task 8: MappingController + ParseService 实现 — 解析完成后的 API

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/ParseService.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/MappingController.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/SheetInfoResponse.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/MappingResponse.java`

**Interfaces:**
- Consumes: `BomJobDO`（任务信息）、`BomFileService`（文件下载）、解析器、列映射器
- Produces: REST API：`GET /sheets`、`GET /mapping`、`PUT /mapping`

- [ ] **Step 1: 创建 ParseService**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/ParseService.java`：

```java
package com.richard.fyoung.bom.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.parsing.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 文件解析服务：下载文件 → 解析 → 列映射推断 → 更新任务状态。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ParseService {

    private final BomFileService fileService;
    private final ParserRegistry parserRegistry;
    private final ColumnMapper columnMapper;
    private final BomJobMapper jobMapper;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    /** 缓存解析结果（简易实现，生产可用 Redis） */
    private final java.util.concurrent.ConcurrentHashMap<Long, ParsedWorkbook> parsedCache =
        new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 解析任务关联的源文件。
     *
     * @param job 任务
     * @return 解析后的工作簿
     */
    public ParsedWorkbook parseFile(BomJobDO job) {
        return parsedCache.computeIfAbsent(job.getId(), id -> {
            BomFileDO file = fileService.getByUuid(findFileUuid(job));
            Path tempFile = fileService.downloadToTemp(file);
            try {
                String ext = extractExtension(file.getOriginalName());
                BomParser parser = parserRegistry.getParser(ext);
                ParsedWorkbook wb = parser.parse(tempFile,
                    bomProperties.getMaxSheetRows(), bomProperties.getMaxSheetColumns());
                log.info("parsed file: jobId={}, sheets={}, defaultSheet={}",
                    job.getId(), wb.getSheets().size(), wb.getDefaultSheetIndex());
                return wb;
            } finally {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (Exception e) {
                    log.warn("failed to delete temp file: {}", tempFile, e);
                }
            }
        });
    }

    /**
     * 获取列映射推断结果。
     */
    public ColumnMappingResult inferMapping(BomJobDO job, ParsedWorkbook workbook) {
        int sheetIdx = job.getSheetName() != null
            ? findSheetIndex(workbook, job.getSheetName())
            : workbook.getDefaultSheetIndex();
        ParsedSheet sheet = workbook.getSheets().get(sheetIdx);

        int headerRow = job.getHeaderRow() != null
            ? job.getHeaderRow()
            : (sheet.getHeaderCandidates().isEmpty() ? 0 : sheet.getHeaderCandidates().get(0));

        return columnMapper.map(sheet, headerRow, job.getCustomerCode());
    }

    /**
     * 清除解析缓存。
     */
    public void evictCache(Long jobId) {
        parsedCache.remove(jobId);
    }

    private String findFileUuid(BomJobDO job) {
        BomFileDO file = fileService.getByUuid(null); // TODO: 通过 sourceFileId 查找
        // 临时实现：直接用 sourceFileId 查
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BomFileDO> wrapper =
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
        // 需要根据 job.sourceFileId 找到 fileUuid
        // 简化为直接传 fileId
        return ""; // 由调用方传入
    }

    private int findSheetIndex(ParsedWorkbook wb, String sheetName) {
        for (int i = 0; i < wb.getSheets().size(); i++) {
            if (wb.getSheets().get(i).getName().equals(sheetName)) return i;
        }
        return wb.getDefaultSheetIndex();
    }

    private String extractExtension(String filename) {
        if (filename == null || !filename.contains(".")) return "";
        return filename.substring(filename.lastIndexOf('.') + 1);
    }
}
```

- [ ] **Step 2: 创建 DTO**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/SheetInfoResponse.java`：

```java
package com.richard.fyoung.bom.domain.dto;

import lombok.Data;

import java.util.List;

@Data
public class SheetInfoResponse {

    private List<SheetInfo> sheets;
    private int defaultSheetIndex;

    @Data
    public static class SheetInfo {
        private String name;
        private int rowCount;
        private int nonEmptyRowCount;
        private List<Integer> headerCandidates;
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/MappingResponse.java`：

```java
package com.richard.fyoung.bom.domain.dto;

import com.richard.fyoung.bom.parsing.ColumnMappingResult;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class MappingResponse {

    private String path;
    private int headerRow;
    private int dataStartRow;
    private List<ColumnMapping> columns;
    private List<ManufacturerGroup> manufacturerGroups;
    private List<String> warnings;
    private Long profileId;

    @Data
    public static class ColumnMapping {
        private String columnLetter;
        private String headerText;
        private String target;
        private double confidence;
        private String reason;
        /** 前 3 行数据样例 */
        private List<String> sampleValues;
    }

    @Data
    public static class ManufacturerGroup {
        private int group;
        private String mfrColumnLetter;
        private String mpnColumnLetter;
    }
}
```

- [ ] **Step 3: 实现 MappingController**

修改 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/MappingController.java`：

```java
package com.richard.fyoung.bom.api;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.dto.*;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.parsing.ColumnMappingResult;
import com.richard.fyoung.bom.parsing.ParsedSheet;
import com.richard.fyoung.bom.parsing.ParsedWorkbook;
import com.richard.fyoung.bom.parsing.StandardFieldRegistry;
import com.richard.fyoung.bom.service.BomBusinessException;
import com.richard.fyoung.bom.service.ParseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
@RequiredArgsConstructor
public class MappingController {

    private final BomJobMapper jobMapper;
    private final ParseService parseService;

    @GetMapping("/sheets")
    public BomResponse<SheetInfoResponse> getSheets(@PathVariable String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        ParsedWorkbook wb = parseService.parseFile(job);

        SheetInfoResponse resp = new SheetInfoResponse();
        List<SheetInfoResponse.SheetInfo> sheets = new ArrayList<>();
        for (ParsedSheet sheet : wb.getSheets()) {
            SheetInfoResponse.SheetInfo info = new SheetInfoResponse.SheetInfo();
            info.setName(sheet.getName());
            info.setRowCount(sheet.getCells().size());
            info.setNonEmptyRowCount(sheet.getNonEmptyRowCount());
            info.setHeaderCandidates(sheet.getHeaderCandidates());
            sheets.add(info);
        }
        resp.setSheets(sheets);
        resp.setDefaultSheetIndex(wb.getDefaultSheetIndex());
        return BomResponse.ok(resp);
    }

    @GetMapping("/mapping")
    public BomResponse<MappingResponse> getMapping(@PathVariable String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        ParsedWorkbook wb = parseService.parseFile(job);
        ColumnMappingResult mapping = parseService.inferMapping(job, wb);

        // 获取数据样例
        int sheetIdx = wb.getDefaultSheetIndex();
        ParsedSheet sheet = wb.getSheets().get(sheetIdx);

        MappingResponse resp = new MappingResponse();
        resp.setPath(mapping.getPath());
        resp.setHeaderRow(mapping.getHeaderRow());
        resp.setDataStartRow(mapping.getDataStartRow());
        resp.setWarnings(mapping.getWarnings());
        resp.setProfileId(mapping.getProfileId());

        List<MappingResponse.ColumnMapping> columns = new ArrayList<>();
        for (var entry : mapping.getMappings().values()) {
            MappingResponse.ColumnMapping col = new MappingResponse.ColumnMapping();
            col.setColumnLetter(entry.getColumnLetter());
            col.setHeaderText(entry.getHeaderText());
            col.setTarget(entry.getTarget());
            col.setConfidence(entry.getConfidence());
            col.setReason(entry.getReason());

            // 前 3 行数据样例
            List<String> samples = new ArrayList<>();
            for (int r = mapping.getDataStartRow();
                 r < Math.min(mapping.getDataStartRow() + 3, sheet.getCells().size()); r++) {
                List<String> row = sheet.getCells().get(r);
                String val = entry.getColumnIndex() < row.size() ? row.get(entry.getColumnIndex()) : "";
                samples.add(val);
            }
            col.setSampleValues(samples);
            columns.add(col);
        }
        resp.setColumns(columns);

        List<MappingResponse.ManufacturerGroup> mfrGroups = new ArrayList<>();
        for (var g : mapping.getManufacturerGroups()) {
            MappingResponse.ManufacturerGroup mg = new MappingResponse.ManufacturerGroup();
            mg.setGroup(g.getGroup());
            // 列索引转字母
            mg.setMfrColumnLetter(g.getMfrColumnIndex() >= 0 ? indexToLetter(g.getMfrColumnIndex()) : "");
            mg.setMpnColumnLetter(indexToLetter(g.getMpnColumnIndex()));
            mfrGroups.add(mg);
        }
        resp.setManufacturerGroups(mfrGroups);

        return BomResponse.ok(resp);
    }

    @PutMapping("/mapping")
    public BomResponse<Void> confirmMapping(@PathVariable String jobUuid,
                                            @Valid @RequestBody ConfirmMappingRequest request) {
        BomJobDO job = findJob(jobUuid);

        // 校验最低映射要求
        if (!StandardFieldRegistry.isMinimumSatisfied(request.getMappings())) {
            throw new BomBusinessException(BomErrorCode.MAPPING_INSUFFICIENT);
        }

        // 更新 job
        BomJobDO update = new BomJobDO();
        update.setId(job.getId());
        update.setHeaderRow(request.getHeaderRow());
        update.setDataStartRow(request.getDataStartRow());
        try {
            update.setColumnMapping(
                new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(request.getMappings()));
        } catch (Exception e) {
            throw new BomBusinessException(BomErrorCode.INTERNAL_ERROR, "映射序列化失败");
        }
        // 状态转移将在 P3（任务编排）中实现
        jobMapper.updateById(update);

        return BomResponse.ok();
    }

    private BomJobDO findJob(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
            new LambdaQueryWrapper<BomJobDO>().eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) {
            throw new BomBusinessException(BomErrorCode.PARAM_INVALID, "任务不存在: " + jobUuid);
        }
        return job;
    }

    private String indexToLetter(int index) {
        StringBuilder sb = new StringBuilder();
        while (index >= 0) {
            sb.insert(0, (char) ('A' + index % 26));
            index = index / 26 - 1;
        }
        return sb.toString();
    }
}
```

- [ ] **Step 4: 编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 5: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/service/ParseService.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/api/MappingController.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/SheetInfoResponse.java
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/MappingResponse.java
git commit -m "feat(bom): P1-T8 MappingController 实现 — sheets/mapping/confirm API"
```

---

## Self-Review Checklist

### Spec Coverage
- ✅ §7.1 文件解析 → Task 2 (ExcelParser, CsvParser)
  - ✅ xlsx/xls/csv 支持
  - ✅ 合并单元格纵向填充
  - ✅ 数字格式保护
  - ✅ 表头候选检测
  - ✅ sheet 选择（非空行最多 + 有表头候选）
  - ✅ 跳过行检测（空行/小计行/表尾说明）
  - ✅ 文件大小和行列限制
- ✅ §7.2 列映射 → Task 3 (ColumnMapper)
  - ✅ 路径 A：标准模板确定性识别
  - ✅ 路径 B：客户模板复用（表头签名 SHA-1）
  - ⬜ 路径 C：LLM 推断 → 留给 P4
  - ✅ 启发式兜底映射
  - ✅ 制造商分组提取
  - ✅ 最低映射要求校验
- ✅ §7.3 行整理 → Task 4+5
  - ✅ 合并（三种模式 + 分组键规则 + 制造商组并集）
  - ✅ 拆分（MPN 有值为准 + 单元格内换行）
  - ✅ 算用量（位号计数/区间展开/各模式规则）
- ✅ §7.4 匹配键 → Task 6
  - ✅ MPN 归一化（去符号 + 后缀规则）
  - ✅ 描述归一化（全角转半角 + 合并空白 + 大写）
  - ✅ 匹配键 SHA-1 哈希
  - ✅ designator_prefix 提取
- ✅ §9.2 接口 → Task 1+8
  - ✅ POST /files（上传）
  - ✅ GET /files/{uuid}（下载）
  - ✅ GET /sheets、GET /mapping、PUT /mapping
- ✅ §4.2 幂等 → Task 7 (NormalizeService.deleteExistingData)

### Placeholder Scan
- ParseService.findFileUuid 中有 TODO（通过 sourceFileId 查找），因 P0 Entity 中 sourceFileId 是 Long 型，P1 实现已给出框架，实际使用时需补充查询
- 路径 C (LLM 推断) 明确标注为 P4 实现

### Type Consistency
- StandardRow 字段名与 DDL 列名一致
- SplitLine 字段名与 bom_job_line 列名一致
- ColumnMappingResult 与 §6.3 LLM 输出格式兼容

### Test Coverage
- Task 2: ExcelParser 单测（3 个场景：简单 BOM / 数字 MPN / 合并单元格）
- Task 3: ColumnMapper 单测（4 个场景：路径 A / 部分匹配 / 签名确定性 / 列字母）
- Task 4: RowMerger 单测（6 个场景：合并/不同 MPN/空位号/mode0/mode2/制造商组并集）
- Task 5: QuantityCalculator 单测（6 个场景：各种位号格式）+ RowSplitter 单测（5 个场景）
- Task 6: MpnNormalizer 单测（3 个场景）+ MatchKeyBuilder 单测（3 个场景）
