package com.richard.fyoung.bom.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.*;

/**
 * 审核工作簿导出：将 bom_match_result 生成带风险标注的审核 Excel。
 * <p>使用 SXSSFWorkbook（流式写入），支持 5000+ 行而不 OOM。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReviewWorkbookExporter {

    private final BomMatchResultMapper resultMapper;
    private final ObjectMapper objectMapper;

    public static final String SHEET_NAME = "BOM Review";

    static final String[] VISIBLE_HEADERS = {
            "序号", "客户物料编码", "描述/规格", "封装", "客户MPN",
            "推荐料号", "匹配来源", "匹配得分", "风险等级", "风险说明",
            "交叉校验", "候选料号2", "候选料号3",
            "审核决策", "指定料号", "审核备注"
    };
    static final String[] HIDDEN_HEADERS = {"extRowId", "resultId", "jobUuid", "version"};

    private static final Map<String, Integer> RISK_ORDER = Map.of(
            "RED", 0, "ORANGE", 1, "YELLOW", 2, "GRAY", 3, "GREEN", 4);

    private static final Set<String> VALID_DECISIONS =
            Set.of("CONFIRM", "PICK_2", "PICK_3", "SPECIFY", "REJECT");

    /**
     * 导出审核工作簿。
     *
     * @param jobId   任务 ID
     * @param jobUuid 任务 UUID（写入隐藏列）
     * @return Excel 字节
     */
    public byte[] export(Long jobId, String jobUuid) {
        List<BomMatchResultDO> results = loadAndSort(jobId);
        String version = String.valueOf(Instant.now().toEpochMilli());

        try (SXSSFWorkbook wb = new SXSSFWorkbook(100)) {
            SXSSFSheet sheet = wb.createSheet(SHEET_NAME);
            CellStyle headerStyle = createHeaderStyle(wb);

            writeHeader(sheet, headerStyle);
            writeDataRows(sheet, results, jobUuid, version);
            applyValidation(sheet, results.size());
            hideColumns(sheet);
            setColumnWidths(sheet);

            return toBytes(wb);
        } catch (IOException e) {
            throw new RuntimeException("Failed to export review workbook", e);
        }
    }

    List<BomMatchResultDO> loadAndSort(Long jobId) {
        List<BomMatchResultDO> results = new ArrayList<>(resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                        .eq(BomMatchResultDO::getJobId, jobId)
                        .orderByAsc(BomMatchResultDO::getSeq)));

        results.sort(Comparator
                .comparingInt((BomMatchResultDO r) -> RISK_ORDER.getOrDefault(r.getRiskLevel(), 5))
                .thenComparingInt(r -> r.getSeq() != null ? r.getSeq() : 0));
        return results;
    }

    private void writeHeader(Sheet sheet, CellStyle style) {
        Row row = sheet.createRow(0);
        int col = 0;
        for (String h : VISIBLE_HEADERS) {
            Cell cell = row.createCell(col++);
            cell.setCellValue(h);
            cell.setCellStyle(style);
        }
        for (String h : HIDDEN_HEADERS) {
            Cell cell = row.createCell(col++);
            cell.setCellValue(h);
            cell.setCellStyle(style);
        }
    }

    private void writeDataRows(Sheet sheet, List<BomMatchResultDO> results,
                                String jobUuid, String version) {
        int rowIdx = 1;
        for (BomMatchResultDO r : results) {
            Row row = sheet.createRow(rowIdx++);
            int col = 0;

            row.createCell(col++).setCellValue(r.getSeq() != null ? r.getSeq() : rowIdx - 1);
            row.createCell(col++).setCellValue(safe(r.getCustMaterialNo()));
            row.createCell(col++).setCellValue(safe(r.getDescription()));
            row.createCell(col++).setCellValue(safe(r.getWrapper()));
            row.createCell(col++).setCellValue(safe(r.getMpnA()));
            row.createCell(col++).setCellValue(safe(r.getMaterialCode()));
            row.createCell(col++).setCellValue(safe(r.getSource()));
            if (r.getScore() != null) {
                row.createCell(col++).setCellValue(r.getScore().doubleValue());
            } else {
                row.createCell(col++).setCellValue("");
            }
            row.createCell(col++).setCellValue(safe(r.getRiskLevel()));
            row.createCell(col++).setCellValue(safe(r.getReasonText()));
            row.createCell(col++).setCellValue(safe(r.getCrossCheckStatus()));

            List<String> alts = parseAltCandidates(r.getAltCandidates());
            row.createCell(col++).setCellValue(alts.size() > 0 ? alts.get(0) : "");
            row.createCell(col++).setCellValue(alts.size() > 1 ? alts.get(1) : "");

            // 审核列（空白供审核人填写）
            row.createCell(col++).setCellValue(""); // 审核决策
            row.createCell(col++).setCellValue(""); // 指定料号
            row.createCell(col++).setCellValue(""); // 审核备注

            // 隐藏列
            row.createCell(col++).setCellValue(safe(r.getExtRowId()));
            row.createCell(col++).setCellValue(r.getId() != null ? String.valueOf(r.getId()) : "");
            row.createCell(col++).setCellValue(jobUuid);
            row.createCell(col).setCellValue(version);
        }
    }

    private void applyValidation(Sheet sheet, int dataRows) {
        if (dataRows == 0) return;
        DataValidationHelper dvh = sheet.getDataValidationHelper();
        DataValidationConstraint dvc = dvh.createExplicitListConstraint(
                VALID_DECISIONS.toArray(new String[0]));
        CellRangeAddressList range = new CellRangeAddressList(1, dataRows, 13, 13);
        DataValidation dv = dvh.createValidation(dvc, range);
        dv.setShowErrorBox(true);
        dv.setErrorStyle(DataValidation.ErrorStyle.WARNING);
        dv.createErrorBox("无效决策", "请选择：CONFIRM, PICK_2, PICK_3, SPECIFY, REJECT");
        sheet.addValidationData(dv);
    }

    private void hideColumns(Sheet sheet) {
        int firstHidden = VISIBLE_HEADERS.length;
        for (int i = firstHidden; i < firstHidden + HIDDEN_HEADERS.length; i++) {
            sheet.setColumnHidden(i, true);
        }
    }

    private void setColumnWidths(Sheet sheet) {
        sheet.setColumnWidth(0, 2000);  // 序号
        sheet.setColumnWidth(1, 5000);  // 客户物料编码
        sheet.setColumnWidth(2, 10000); // 描述
        sheet.setColumnWidth(3, 3000);  // 封装
        sheet.setColumnWidth(5, 5000);  // 推荐料号
        sheet.setColumnWidth(8, 3000);  // 风险等级
        sheet.setColumnWidth(9, 8000);  // 风险说明
        sheet.setColumnWidth(13, 4000); // 审核决策
    }

    private CellStyle createHeaderStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setBold(true);
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    @SuppressWarnings("unchecked")
    private List<String> parseAltCandidates(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private byte[] toBytes(SXSSFWorkbook wb) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        wb.write(bos);
        wb.dispose();
        return bos.toByteArray();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
