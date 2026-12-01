package com.richard.fyoung.bom.review;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * 最终 BOM 导出：审核完成后生成标准格式的结果 Excel。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FinalBomExporter {

    private final BomMatchResultMapper resultMapper;

    static final String[] HEADERS = {
            "客户物料编码", "描述/规格", "封装", "客户MPN",
            "HET物料编码", "匹配来源", "审核决策", "风险等级",
            "匹配得分", "审核备注"
    };

    /**
     * 导出最终 BOM Excel。
     *
     * @param jobId 任务 ID
     * @return Excel 字节
     */
    public byte[] export(Long jobId) {
        List<BomMatchResultDO> results = resultMapper.selectList(
                new LambdaQueryWrapper<BomMatchResultDO>()
                        .eq(BomMatchResultDO::getJobId, jobId)
                        .isNotNull(BomMatchResultDO::getReviewDecision)
                        .orderByAsc(BomMatchResultDO::getSeq));

        try (SXSSFWorkbook wb = new SXSSFWorkbook(100)) {
            Sheet sheet = wb.createSheet("Final BOM");
            CellStyle headerStyle = createHeaderStyle(wb);
            CellStyle rejectStyle = createRejectStyle(wb);

            writeHeader(sheet, headerStyle);
            writeDataRows(sheet, results, rejectStyle);

            return toBytes(wb);
        } catch (IOException e) {
            throw new RuntimeException("Failed to export final BOM", e);
        }
    }

    private void writeHeader(Sheet sheet, CellStyle style) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < HEADERS.length; i++) {
            Cell cell = row.createCell(i);
            cell.setCellValue(HEADERS[i]);
            cell.setCellStyle(style);
        }
    }

    private void writeDataRows(Sheet sheet, List<BomMatchResultDO> results, CellStyle rejectStyle) {
        int rowIdx = 1;
        for (BomMatchResultDO r : results) {
            Row row = sheet.createRow(rowIdx++);
            boolean isRejected = "REJECT".equals(r.getReviewDecision());

            int col = 0;
            row.createCell(col++).setCellValue(safe(r.getCustMaterialNo()));
            row.createCell(col++).setCellValue(safe(r.getDescription()));
            row.createCell(col++).setCellValue(safe(r.getWrapper()));
            row.createCell(col++).setCellValue(safe(r.getMpnA()));
            row.createCell(col++).setCellValue(isRejected ? "" : safe(r.getFinalMaterialCode()));
            row.createCell(col++).setCellValue(safe(r.getSource()));
            row.createCell(col++).setCellValue(safe(r.getReviewDecision()));
            row.createCell(col++).setCellValue(safe(r.getRiskLevel()));
            if (r.getScore() != null) {
                row.createCell(col++).setCellValue(r.getScore().doubleValue());
            } else {
                row.createCell(col++).setCellValue("");
            }
            row.createCell(col).setCellValue(safe(r.getReviewerComment()));

            if (isRejected) {
                for (int i = 0; i < HEADERS.length; i++) {
                    Cell cell = row.getCell(i);
                    if (cell != null) cell.setCellStyle(rejectStyle);
                }
            }
        }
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

    private CellStyle createRejectStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setColor(IndexedColors.RED.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.ROSE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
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
