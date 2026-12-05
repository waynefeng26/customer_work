package com.richard.fyoung.bom.convert.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.*;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.llm.ColumnMappingNode;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.*;

/**
 * 客户 BOM Excel 格式转换服务实现。
 * <p>实现三条映射路径：
 * <ul>
 *   <li>路径 A：标准模板精确匹配（确定性，0 token）</li>
 *   <li>路径 B：客户模板历史复用（确定性，0 token）</li>
 *   <li>路径 C：LLM AI 推断（~4K token/次）</li>
 * </ul>
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelConvertServiceImpl implements ExcelConvertService {

    private final BomColumnProfileMapper profileMapper;
    private final ObjectMapper objectMapper;
    private final ColumnMappingNode columnMappingNode;

    private static final int MAX_HEADER_SCAN_ROWS = 20;
    private static final int PREVIEW_ROWS = 12;
    private static final double HEADER_SCORE_THRESHOLD = 0.3;

    // ==================== parseHeaders ====================

    @Override
    public ExcelParseResult parseHeaders(InputStream fileInputStream, String fileName) {
        try (Workbook workbook = WorkbookFactory.create(fileInputStream)) {
            ExcelParseResult result = new ExcelParseResult();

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

            Sheet mainSheet = findMainSheet(workbook);
            if (mainSheet == null) {
                result.setHeaderCandidates(List.of());
                result.setPreviewRows(List.of());
                return result;
            }

            result.setHeaderCandidates(detectHeaderCandidates(mainSheet));
            result.setPreviewRows(extractPreviewRows(mainSheet, result.getHeaderCandidates()));
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Excel 解析失败: " + e.getMessage(), e);
        }
    }

    // ==================== inferColumnMapping ====================

    @Override
    public ColumnMappingResult inferColumnMapping(String customerCode, ExcelParseResult parseResult) {
        if (parseResult.getHeaderCandidates() == null || parseResult.getHeaderCandidates().isEmpty()) {
            return emptyResult();
        }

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

        // 路径 C: LLM 推断
        return invokeLlmMapping(customerCode, parseResult, best, signature);
    }

    // ==================== convert ====================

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

            // 2. 构建列索引映射: 标准标签 → 源列索引
            Map<String, Integer> sourceColIndex = buildSourceColumnIndex(
                sourceSheet, mapping.getHeaderRow(), mapping.getMapping());

            // 3. 逐行转换
            int dataStartRow = mapping.getHeaderRow() + 1;
            int targetRowNum = 1;
            int unitLabelIdx = orderedLabels.indexOf("单位");

            for (int i = dataStartRow; i <= sourceSheet.getLastRowNum(); i++) {
                Row sourceRow = sourceSheet.getRow(i);
                if (sourceRow == null || isEmptyRow(sourceRow)) continue;

                Row targetRow = targetSheet.createRow(targetRowNum++);
                for (int j = 0; j < orderedLabels.size(); j++) {
                    String label = orderedLabels.get(j);
                    Integer srcColIdx = sourceColIndex.get(label);
                    if (srcColIdx != null) {
                        Cell srcCell = sourceRow.getCell(srcColIdx);
                        if (srcCell != null) {
                            String value = getCellValueAsString(srcCell);
                            if (value != null && !value.isEmpty()) {
                                targetRow.createCell(j).setCellValue(value);
                            }
                        }
                    }
                }

                // 单位列缺失时默认 PCS
                Cell unitCell = targetRow.getCell(unitLabelIdx);
                if (unitCell == null || unitCell.getStringCellValue() == null
                        || unitCell.getStringCellValue().isBlank()) {
                    if (unitCell == null) {
                        unitCell = targetRow.createCell(unitLabelIdx);
                    }
                    unitCell.setCellValue("PCS");
                }
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            targetWorkbook.write(baos);
            targetWorkbook.dispose();
            return baos.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Excel 格式转换失败: " + e.getMessage(), e);
        }
    }

    // ==================== 路径 B: 客户模板查询 ====================

    private ColumnMappingResult matchFromProfile(String customerCode, String signature, List<String> headers) {
        BomColumnProfileDO exactMatch = profileMapper.selectOne(
            new LambdaQueryWrapper<BomColumnProfileDO>()
                .eq(BomColumnProfileDO::getCustomerCode, customerCode)
                .eq(BomColumnProfileDO::getHeaderSignature, signature)
                .last("LIMIT 1"));

        if (exactMatch != null) {
            log.info("路径 B 命中：客户模板精确匹配，profileId={}", exactMatch.getId());
            return buildFromProfile(exactMatch, 0.95);
        }

        // 模糊匹配：同客户的其他模板，计算重合率
        List<BomColumnProfileDO> customerProfiles = profileMapper.selectList(
            new LambdaQueryWrapper<BomColumnProfileDO>()
                .eq(BomColumnProfileDO::getCustomerCode, customerCode)
                .orderByDesc(BomColumnProfileDO::getUpdatedAt)
                .last("LIMIT 5"));

        for (BomColumnProfileDO profile : customerProfiles) {
            double overlap = computeOverlap(headers, profile);
            if (overlap >= 0.8) {
                log.info("路径 B 部分命中：重合率 {}，作为参考传给 LLM", overlap);
                break;
            }
        }

        return null;
    }

    @SuppressWarnings("unchecked")
    private ColumnMappingResult buildFromProfile(BomColumnProfileDO profile, double confidence) {
        ColumnMappingResult result = new ColumnMappingResult();
        result.setSource(ColumnMappingResult.MappingSource.PROFILE);
        result.setProfileId(profile.getId());
        result.setConfidence(confidence);
        result.setHeaderSignature(profile.getHeaderSignature());
        try {
            Map<String, String> mapping = objectMapper.readValue(
                profile.getMapping(), new TypeReference<Map<String, String>>() {});
            result.setMapping(mapping);
        } catch (Exception e) {
            log.error("Failed to parse profile mapping JSON: profileId={}", profile.getId(), e);
            result.setMapping(Map.of());
        }
        result.setUnmappedColumns(List.of());
        return result;
    }

    private double computeOverlap(List<String> headers, BomColumnProfileDO profile) {
        try {
            Map<String, String> profileMapping = objectMapper.readValue(
                profile.getMapping(), new TypeReference<Map<String, String>>() {});
            Set<String> profileHeaders = new HashSet<>();
            profileMapping.values().forEach(v -> profileHeaders.add(StandardTemplateFields.normalize(v)));
            long matched = headers.stream()
                .map(StandardTemplateFields::normalize)
                .filter(profileHeaders::contains)
                .count();
            return headers.isEmpty() ? 0.0 : (double) matched / headers.size();
        } catch (Exception e) {
            return 0.0;
        }
    }

    // ==================== 路径 C: LLM 推断 ====================

    private ColumnMappingResult invokeLlmMapping(String customerCode,
            ExcelParseResult parseResult, ExcelParseResult.HeaderCandidate best,
            String signature) {
        List<BomColumnProfileDO> refProfiles = profileMapper.selectList(
            new LambdaQueryWrapper<BomColumnProfileDO>()
                .eq(BomColumnProfileDO::getCustomerCode, customerCode)
                .orderByDesc(BomColumnProfileDO::getUpdatedAt)
                .last("LIMIT 3"));

        ColumnMappingResult llmResult = columnMappingNode.infer(
            null, null, parseResult, best, refProfiles);

        if (llmResult != null) {
            llmResult.setHeaderSignature(signature);
            log.info("路径 C 完成：LLM 推断列映射，confidence={}", llmResult.getConfidence());
            return llmResult;
        }

        log.warn("路径 C 失败：退化为用户手动映射");
        ColumnMappingResult empty = emptyResult();
        empty.setHeaderRow(best.getHeaderRow());
        empty.setSheetIndex(best.getSheetIndex());
        empty.setHeaderSignature(signature);
        empty.setUnmappedColumns(best.getColumns());
        return empty;
    }

    // ==================== parseHeaders 辅助方法 ====================

    /**
     * 找主 sheet：优先名称含 "bom" 的 sheet 中数据行最多的；
     * 没有含 "bom" 的 sheet 时，取全部 sheet 中数据行最多的。
     * <p>数据行数按 {@link Sheet#getLastRowNum()} 近似（与"非空 sheet"判定口径一致），
     * 行数并列时取工作簿顺序靠前的 sheet；所有 sheet 都无数据时返回 null。</p>
     */
    private Sheet findMainSheet(Workbook workbook) {
        if (workbook.getNumberOfSheets() == 0) return null;

        Sheet bestBomSheet = null;
        Sheet bestSheet = null;
        int bestBomLastRowNum = 0;
        int bestLastRowNum = 0;

        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            Sheet sheet = workbook.getSheetAt(i);
            int lastRowNum = sheet.getLastRowNum();
            if (lastRowNum <= 0) continue; // 空表或仅一行，沿用"有数据"判定

            if (lastRowNum > bestLastRowNum) {
                bestLastRowNum = lastRowNum;
                bestSheet = sheet;
            }
            if (sheet.getSheetName().toLowerCase().contains("bom")
                    && lastRowNum > bestBomLastRowNum) {
                bestBomLastRowNum = lastRowNum;
                bestBomSheet = sheet;
            }
        }

        return bestBomSheet != null ? bestBomSheet : bestSheet;
    }

    private List<ExcelParseResult.HeaderCandidate> detectHeaderCandidates(Sheet sheet) {
        List<ExcelParseResult.HeaderCandidate> candidates = new ArrayList<>();
        int lastCol = estimateColumnCount(sheet);
        if (lastCol == 0) return candidates;

        int scanRows = Math.min(MAX_HEADER_SCAN_ROWS, sheet.getLastRowNum() + 1);
        for (int r = 0; r < scanRows; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;

            int nonEmpty = 0;
            int textCells = 0;
            int numericCells = 0;
            int totalCells = Math.min(row.getLastCellNum(), lastCol);
            if (totalCells <= 0) continue;

            List<String> columns = new ArrayList<>();
            for (int c = 0; c < totalCells; c++) {
                Cell cell = row.getCell(c);
                String value = getCellValueAsString(cell);
                columns.add(value != null ? value : "");
                if (value != null && !value.isBlank()) {
                    nonEmpty++;
                    if (cell != null && cell.getCellType() == CellType.NUMERIC) {
                        numericCells++;
                    } else {
                        textCells++;
                    }
                }
            }

            if (nonEmpty < 3) continue;

            double nonEmptyRatio = (double) nonEmpty / totalCells;
            double textRatio = nonEmpty > 0 ? (double) textCells / nonEmpty : 0;
            double numericPenalty = nonEmpty > 0 ? 1.0 - (double) numericCells / nonEmpty : 1.0;
            double score = nonEmptyRatio * textRatio * numericPenalty;

            if (score >= HEADER_SCORE_THRESHOLD) {
                ExcelParseResult.HeaderCandidate hc = new ExcelParseResult.HeaderCandidate();
                hc.setSheetIndex(sheet.getWorkbook().getSheetIndex(sheet));
                hc.setHeaderRow(r);
                hc.setColumns(columns);
                hc.setConfidence(score);
                candidates.add(hc);
            }
        }

        candidates.sort((a, b) -> Double.compare(b.getConfidence(), a.getConfidence()));
        return candidates;
    }

    private int estimateColumnCount(Sheet sheet) {
        int max = 0;
        int scanRows = Math.min(10, sheet.getLastRowNum() + 1);
        for (int r = 0; r < scanRows; r++) {
            Row row = sheet.getRow(r);
            if (row != null && row.getLastCellNum() > max) {
                max = row.getLastCellNum();
            }
        }
        return max;
    }

    private List<Map<String, String>> extractPreviewRows(
            Sheet sheet, List<ExcelParseResult.HeaderCandidate> candidates) {
        if (candidates.isEmpty()) return List.of();

        int startRow = candidates.get(0).getHeaderRow();
        List<String> headers = candidates.get(0).getColumns();
        List<Map<String, String>> preview = new ArrayList<>();

        for (int r = startRow; r <= Math.min(startRow + PREVIEW_ROWS, sheet.getLastRowNum()); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            Map<String, String> rowMap = new LinkedHashMap<>();
            for (int c = 0; c < headers.size(); c++) {
                String key = c < headers.size() ? headers.get(c) : "col_" + c;
                if (key == null || key.isBlank()) key = "col_" + c;
                Cell cell = row.getCell(c);
                rowMap.put(key, getCellValueAsString(cell));
            }
            preview.add(rowMap);
        }
        return preview;
    }

    // ==================== convert 辅助方法 ====================

    /**
     * 构建 标准标签 → 源列索引 的映射。
     * @param mapping key=标准标签，value=客户Excel列名
     */
    private Map<String, Integer> buildSourceColumnIndex(
            Sheet sheet, int headerRowNum, Map<String, String> mapping) {
        Row headerRow = sheet.getRow(headerRowNum);
        if (headerRow == null) return Map.of();

        Map<String, Integer> headerToCol = new LinkedHashMap<>();
        for (int c = 0; c < headerRow.getLastCellNum(); c++) {
            Cell cell = headerRow.getCell(c);
            String value = getCellValueAsString(cell);
            if (value != null && !value.isBlank()) {
                headerToCol.put(value.strip(), c);
            }
        }

        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            String standardLabel = entry.getKey();
            String customerHeader = entry.getValue();
            Integer colIdx = headerToCol.get(customerHeader.strip());
            if (colIdx != null) {
                result.put(standardLabel, colIdx);
            }
        }
        return result;
    }

    static String getCellValueAsString(Cell cell) {
        if (cell == null) return null;
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield cell.getLocalDateTimeCellValue().toString();
                }
                double val = cell.getNumericCellValue();
                if (val == Math.floor(val) && !Double.isInfinite(val)) {
                    yield String.valueOf((long) val);
                }
                yield String.valueOf(val);
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> {
                try {
                    yield cell.getStringCellValue();
                } catch (Exception e) {
                    try {
                        yield String.valueOf(cell.getNumericCellValue());
                    } catch (Exception e2) {
                        yield cell.getCellFormula();
                    }
                }
            }
            case BLANK -> "";
            default -> null;
        };
    }

    private boolean isEmptyRow(Row row) {
        for (int c = 0; c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c);
            String val = getCellValueAsString(cell);
            if (val != null && !val.isBlank()) return false;
        }
        return true;
    }

    private ColumnMappingResult emptyResult() {
        ColumnMappingResult result = new ColumnMappingResult();
        result.setSource(ColumnMappingResult.MappingSource.MANUAL);
        result.setMapping(Map.of());
        result.setConfidence(0.0);
        result.setUnmappedColumns(List.of());
        return result;
    }
}
