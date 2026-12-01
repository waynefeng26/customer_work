package com.richard.fyoung.bom.review;

import com.richard.fyoung.bom.domain.entity.BomReviewLineDO;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * 审核工作簿回收：解析审核后的 Excel，校验并转换为 {@link BomReviewLineDO} 列表。
 */
@Slf4j
@Component
public class ReviewWorkbookImporter {

    private static final Set<String> VALID_DECISIONS =
            Set.of("CONFIRM", "PICK_2", "PICK_3", "SPECIFY", "REJECT");

    private static final int COL_DECISION = 13;      // N 列
    private static final int COL_SPECIFIED_CODE = 14; // O 列
    private static final int COL_COMMENT = 15;        // P 列
    private static final int COL_EXT_ROW_ID = 16;     // Q 列（隐藏）
    private static final int COL_RESULT_ID = 17;      // R 列（隐藏）
    private static final int COL_JOB_UUID = 18;       // S 列（隐藏）
    private static final int COL_VERSION = 19;        // T 列（隐藏）
    private static final int COL_ALT2 = 11;           // L 列（候选料号2）
    private static final int COL_ALT3 = 12;           // M 列（候选料号3）

    /**
     * 导入并校验审核工作簿。
     *
     * @param excelStream     上传的 Excel 流
     * @param expectedJobUuid 期望的 jobUuid
     * @return 导入结果
     */
    public ImportResult importReview(InputStream excelStream, String expectedJobUuid) {
        try (Workbook wb = WorkbookFactory.create(excelStream)) {
            Sheet sheet = wb.getSheet(ReviewWorkbookExporter.SHEET_NAME);
            if (sheet == null) {
                return rejected("Sheet '" + ReviewWorkbookExporter.SHEET_NAME + "' not found");
            }

            String metaError = validateMeta(sheet, expectedJobUuid);
            if (metaError != null) {
                return rejected(metaError);
            }

            return parseRows(sheet);
        } catch (IOException e) {
            log.error("Failed to read review workbook", e);
            return rejected("无法读取 Excel 文件: " + e.getMessage());
        }
    }

    /**
     * 校验隐藏列元数据（仅检查第一个数据行的 jobUuid）。
     */
    String validateMeta(Sheet sheet, String expectedJobUuid) {
        Row firstDataRow = sheet.getRow(1);
        if (firstDataRow == null) {
            return "审核文件无数据行";
        }

        String actualJobUuid = cellText(firstDataRow, COL_JOB_UUID);
        if (!expectedJobUuid.equals(actualJobUuid)) {
            return "jobUuid 不匹配: 期望 " + expectedJobUuid + ", 实际 " + actualJobUuid;
        }
        return null;
    }

    ImportResult parseRows(Sheet sheet) {
        List<BomReviewLineDO> lines = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int totalRows = 0;
        int validRows = 0;
        int invalidRows = 0;
        int skippedRows = 0;

        for (int i = 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;

            String extRowId = cellText(row, COL_EXT_ROW_ID);
            if (extRowId.isBlank()) continue;

            totalRows++;
            String decision = cellText(row, COL_DECISION).trim().toUpperCase();

            if (decision.isBlank()) {
                skippedRows++;
                continue;
            }

            if (!VALID_DECISIONS.contains(decision)) {
                invalidRows++;
                warnings.add("行 " + (i + 1) + ": 无效决策 '" + decision + "'");
                continue;
            }

            String specifiedCode = cellText(row, COL_SPECIFIED_CODE).trim();
            String comment = cellText(row, COL_COMMENT).trim();
            String resultIdStr = cellText(row, COL_RESULT_ID).trim();

            // SPECIFY 必须有料号
            if ("SPECIFY".equals(decision) && specifiedCode.isBlank()) {
                invalidRows++;
                warnings.add("行 " + (i + 1) + ": SPECIFY 决策缺少指定料号");
                continue;
            }

            // PICK_2 检查候选
            if ("PICK_2".equals(decision)) {
                String alt2 = cellText(row, COL_ALT2).trim();
                if (alt2.isBlank()) {
                    invalidRows++;
                    warnings.add("行 " + (i + 1) + ": PICK_2 决策缺少候选料号2");
                    continue;
                }
                specifiedCode = alt2;
            }

            // PICK_3 检查候选
            if ("PICK_3".equals(decision)) {
                String alt3 = cellText(row, COL_ALT3).trim();
                if (alt3.isBlank()) {
                    invalidRows++;
                    warnings.add("行 " + (i + 1) + ": PICK_3 决策缺少候选料号3");
                    continue;
                }
                specifiedCode = alt3;
            }

            Long resultId = null;
            try {
                if (!resultIdStr.isBlank()) {
                    resultId = Long.parseLong(resultIdStr.split("\\.")[0]);
                }
            } catch (NumberFormatException ignored) {
                log.warn("Invalid resultId '{}' at row {}", resultIdStr, i + 1);
            }

            BomReviewLineDO line = new BomReviewLineDO();
            line.setDecision(decision);
            line.setSpecifiedCode(specifiedCode.isBlank() ? null : specifiedCode);
            line.setComment(comment.isBlank() ? null : comment);
            line.setResultId(resultId);
            line.setValid(true);

            lines.add(line);
            validRows++;
        }

        return ImportResult.builder()
                .valid(true)
                .lines(lines)
                .totalRows(totalRows)
                .validRows(validRows)
                .invalidRows(invalidRows)
                .skippedRows(skippedRows)
                .warnings(warnings)
                .build();
    }

    static String cellText(Row row, int col) {
        Cell cell = row.getCell(col);
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> String.valueOf((long) cell.getNumericCellValue());
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> "";
        };
    }

    private static ImportResult rejected(String reason) {
        return ImportResult.builder()
                .valid(false)
                .rejectReason(reason)
                .lines(List.of())
                .warnings(List.of())
                .build();
    }
}
