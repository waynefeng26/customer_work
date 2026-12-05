package com.richard.fyoung.bom.convert;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.impl.ExcelConvertServiceImpl;
import com.richard.fyoung.bom.llm.ColumnMappingNode;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * ExcelConvertServiceImpl 单元测试。
 * <p>使用 POI 在内存中创建测试 Excel，纯 JUnit 无需 Spring 上下文。</p>
 */
class ExcelConvertServiceImplTest {

    private ExcelConvertServiceImpl service;

    @BeforeEach
    void setUp() {
        BomColumnProfileMapper profileMapper = mock(BomColumnProfileMapper.class);
        ColumnMappingNode columnMappingNode = mock(ColumnMappingNode.class);
        service = new ExcelConvertServiceImpl(
            profileMapper, new ObjectMapper(), columnMappingNode);
    }

    // ==================== parseHeaders 测试 ====================

    @Nested
    class ParseHeaders {

        @Test
        void standardTemplate_detectedCorrectly() throws Exception {
            byte[] excel = createStandardTemplateExcel();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "standard.xlsx");

            assertNotNull(result);
            assertFalse(result.getSheets().isEmpty());
            assertFalse(result.getHeaderCandidates().isEmpty());

            ExcelParseResult.HeaderCandidate best = result.getHeaderCandidates().get(0);
            assertTrue(best.getColumns().contains("客户物料编码"),
                "应检测到标准列头：" + best.getColumns());
        }

        @Test
        void englishHeaders_detected() throws Exception {
            byte[] excel = createEnglishBomExcel();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "english.xlsx");

            assertNotNull(result);
            assertFalse(result.getHeaderCandidates().isEmpty());
            ExcelParseResult.HeaderCandidate best = result.getHeaderCandidates().get(0);
            assertTrue(best.getColumns().contains("Part Number"));
        }

        @Test
        void headerNotInFirstRow_detected() throws Exception {
            byte[] excel = createExcelWithHeaderOffset(3);
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "offset.xlsx");

            assertNotNull(result);
            assertFalse(result.getHeaderCandidates().isEmpty());
            ExcelParseResult.HeaderCandidate best = result.getHeaderCandidates().get(0);
            assertEquals(3, best.getHeaderRow(), "表头应在第 3 行");
        }

        @Test
        void previewRows_returned() throws Exception {
            byte[] excel = createStandardTemplateExcel();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "standard.xlsx");

            assertNotNull(result.getPreviewRows());
            assertFalse(result.getPreviewRows().isEmpty());
        }

        @Test
        void multipleSheets_sheetsInfoReturned() throws Exception {
            byte[] excel = createMultiSheetExcel();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "multi.xlsx");

            assertEquals(2, result.getSheets().size());
        }

        @Test
        void emptyExcel_emptyResult() throws Exception {
            byte[] excel = createEmptyExcel();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "empty.xlsx");

            assertNotNull(result);
            assertTrue(result.getHeaderCandidates().isEmpty());
        }

        @Test
        void bomSheets_mostDataRowsPreferred() throws Exception {
            // 两个名称含 bom 的 sheet：取数据行最多的（第二个），而非第一个
            byte[] excel = createBomSheetsWithDifferentRows();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "bom-multi.xlsx");

            assertFalse(result.getHeaderCandidates().isEmpty());
            assertEquals(1, result.getHeaderCandidates().get(0).getSheetIndex(),
                "应选数据行最多的 bom sheet");
        }

        @Test
        void noBomSheet_mostDataRowsPreferred() throws Exception {
            // 没有 bom 命名的 sheet：取数据行最多的（第二个）
            byte[] excel = createNonBomSheetsWithDifferentRows();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "nobom.xlsx");

            assertFalse(result.getHeaderCandidates().isEmpty());
            assertEquals(1, result.getHeaderCandidates().get(0).getSheetIndex(),
                "没有 bom sheet 时应选数据行最多的");
        }

        @Test
        void bomSheetPreferredOverLargerNonBomSheet() throws Exception {
            // bom 命名优先级行数：非 bom sheet 数据行更多，仍应选 bom sheet（index 1）
            byte[] excel = createBomAndLargerNonBomSheets();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "bom-priority.xlsx");

            assertFalse(result.getHeaderCandidates().isEmpty());
            assertEquals(1, result.getHeaderCandidates().get(0).getSheetIndex(),
                "含 bom 的 sheet 应优先于数据行更多的非 bom sheet");
        }

        @Test
        void emptyBomSheet_fallbackToDataSheet() throws Exception {
            // 含 bom 的 sheet 均无数据：回落到数据行最多的 sheet（index 1）
            byte[] excel = createEmptyBomAndDataSheets();
            ExcelParseResult result = service.parseHeaders(
                new ByteArrayInputStream(excel), "bom-empty.xlsx");

            assertFalse(result.getHeaderCandidates().isEmpty());
            assertEquals(1, result.getHeaderCandidates().get(0).getSheetIndex(),
                "bom sheet 无数据时应回落到有数据的 sheet");
        }
    }

    // ==================== convert 测试 ====================

    @Nested
    class Convert {

        @Test
        void standardTemplate_identityConvert() throws Exception {
            byte[] sourceExcel = createStandardTemplateExcel();
            ColumnMappingResult mapping = StandardTemplateFields.matchStandardTemplate(
                StandardTemplateFields.ORDERED_LABELS);
            mapping.setHeaderRow(0);
            mapping.setSheetIndex(0);

            byte[] output = service.convert(
                new ByteArrayInputStream(sourceExcel), "standard.xlsx", mapping);

            assertNotNull(output);
            assertTrue(output.length > 0);

            // 验证输出 Excel
            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(output))) {
                Sheet sheet = wb.getSheetAt(0);
                Row header = sheet.getRow(0);
                assertEquals("客户物料编码", header.getCell(0).getStringCellValue());
                assertEquals("客户物料名称", header.getCell(1).getStringCellValue());
                assertEquals(30, countNonEmptyCells(header), "应有 30 列标准表头");

                Row dataRow = sheet.getRow(1);
                assertNotNull(dataRow, "应有数据行");
                assertEquals("MAT-001", dataRow.getCell(0).getStringCellValue());
            }
        }

        @Test
        void englishMapping_converts() throws Exception {
            byte[] sourceExcel = createEnglishBomExcel();

            Map<String, String> mapping = new LinkedHashMap<>();
            mapping.put("客户物料编码", "Part Number");
            mapping.put("客户物料名称", "Part Name");
            mapping.put("描述/规格", "Description");
            mapping.put("数量", "Qty");
            mapping.put("制造商名称1", "Manufacturer");
            mapping.put("制造商物料编码1", "MPN");

            ColumnMappingResult colMapping = new ColumnMappingResult();
            colMapping.setMapping(mapping);
            colMapping.setHeaderRow(0);
            colMapping.setSheetIndex(0);

            byte[] output = service.convert(
                new ByteArrayInputStream(sourceExcel), "english.xlsx", colMapping);

            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(output))) {
                Sheet sheet = wb.getSheetAt(0);
                assertEquals("BOM", sheet.getSheetName());
                Row header = sheet.getRow(0);
                assertEquals("客户物料编码", header.getCell(0).getStringCellValue());

                Row dataRow = sheet.getRow(1);
                assertNotNull(dataRow);
                assertEquals("PN-001", dataRow.getCell(0).getStringCellValue());
            }
        }

        @Test
        void missingUnit_defaultsPCS() throws Exception {
            byte[] sourceExcel = createExcelWithNoUnit();

            Map<String, String> mapping = new LinkedHashMap<>();
            mapping.put("客户物料编码", "Part");
            mapping.put("数量", "Qty");

            ColumnMappingResult colMapping = new ColumnMappingResult();
            colMapping.setMapping(mapping);
            colMapping.setHeaderRow(0);
            colMapping.setSheetIndex(0);

            byte[] output = service.convert(
                new ByteArrayInputStream(sourceExcel), "nounit.xlsx", colMapping);

            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(output))) {
                Row dataRow = wb.getSheetAt(0).getRow(1);
                int unitIdx = StandardTemplateFields.ORDERED_LABELS.indexOf("单位");
                assertEquals("PCS", dataRow.getCell(unitIdx).getStringCellValue());
            }
        }
    }

    // ==================== Excel 生成辅助方法 ====================

    private byte[] createStandardTemplateExcel() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("BOM");
            Row header = sheet.createRow(0);
            List<String> labels = StandardTemplateFields.ORDERED_LABELS;
            for (int i = 0; i < labels.size(); i++) {
                header.createCell(i).setCellValue(labels.get(i));
            }
            // 2 行数据
            for (int r = 1; r <= 2; r++) {
                Row row = sheet.createRow(r);
                row.createCell(0).setCellValue("MAT-00" + r);
                row.createCell(1).setCellValue("电阻" + r);
                row.createCell(2).setCellValue("10K 0402");
                row.createCell(3).setCellValue("0402");
                row.createCell(4).setCellValue("R" + r);
                row.createCell(5).setCellValue(r * 10);
                row.createCell(6).setCellValue("PCS");
            }
            return toBytes(wb);
        }
    }

    private byte[] createEnglishBomExcel() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Part Number");
            header.createCell(1).setCellValue("Part Name");
            header.createCell(2).setCellValue("Description");
            header.createCell(3).setCellValue("Qty");
            header.createCell(4).setCellValue("Manufacturer");
            header.createCell(5).setCellValue("MPN");

            Row row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("PN-001");
            row1.createCell(1).setCellValue("Resistor");
            row1.createCell(2).setCellValue("10K 0402");
            row1.createCell(3).setCellValue(100);
            row1.createCell(4).setCellValue("Yageo");
            row1.createCell(5).setCellValue("RC0402FR-0710KL");

            return toBytes(wb);
        }
    }

    private byte[] createExcelWithHeaderOffset(int headerRow) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Sheet1");
            // 前几行是空的或者注释
            for (int r = 0; r < headerRow; r++) {
                Row row = sheet.createRow(r);
                if (r == 0) row.createCell(0).setCellValue("BOM 清单 - 客户XXX");
            }
            Row header = sheet.createRow(headerRow);
            header.createCell(0).setCellValue("Part Number");
            header.createCell(1).setCellValue("Description");
            header.createCell(2).setCellValue("Qty");
            header.createCell(3).setCellValue("Manufacturer");
            header.createCell(4).setCellValue("MPN");
            header.createCell(5).setCellValue("Package");

            Row data = sheet.createRow(headerRow + 1);
            data.createCell(0).setCellValue("PN-001");
            data.createCell(1).setCellValue("10K Resistor");
            data.createCell(2).setCellValue(50);
            data.createCell(3).setCellValue("Samsung");
            data.createCell(4).setCellValue("RC0402FR");
            data.createCell(5).setCellValue("0402");

            return toBytes(wb);
        }
    }

    private byte[] createMultiSheetExcel() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet s1 = wb.createSheet("BOM");
            Row h1 = s1.createRow(0);
            h1.createCell(0).setCellValue("Part");
            h1.createCell(1).setCellValue("Qty");
            s1.createRow(1).createCell(0).setCellValue("P1");

            Sheet s2 = wb.createSheet("Summary");
            Row h2 = s2.createRow(0);
            h2.createCell(0).setCellValue("Total");
            s2.createRow(1).createCell(0).setCellValue("100");

            return toBytes(wb);
        }
    }

    private byte[] createEmptyExcel() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("Sheet1");
            return toBytes(wb);
        }
    }

    /** 两个名称含 bom 的 sheet，第二个数据行更多（应被选为主 sheet）。 */
    private byte[] createBomSheetsWithDifferentRows() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            writeSheetWithHeaderAndData(wb.createSheet("BOM"), 1);
            writeSheetWithHeaderAndData(wb.createSheet("BOM-Backup"), 3);
            return toBytes(wb);
        }
    }

    /** 两个不含 bom 的 sheet，第二个数据行更多（应被选为主 sheet）。 */
    private byte[] createNonBomSheetsWithDifferentRows() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            writeSheetWithHeaderAndData(wb.createSheet("Summary"), 1);
            writeSheetWithHeaderAndData(wb.createSheet("Detail"), 3);
            return toBytes(wb);
        }
    }

    /** 非 bom sheet（index 0）数据行更多，bom sheet（index 1）行数少——bom 命名应胜出。 */
    private byte[] createBomAndLargerNonBomSheets() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            writeSheetWithHeaderAndData(wb.createSheet("Data"), 5);
            writeSheetWithHeaderAndData(wb.createSheet("BOM"), 1);
            return toBytes(wb);
        }
    }

    /** bom sheet 无数据，非 bom sheet（index 1）有数据——应回落到有数据的 sheet。 */
    private byte[] createEmptyBomAndDataSheets() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("BOM");
            writeSheetWithHeaderAndData(wb.createSheet("Data"), 2);
            return toBytes(wb);
        }
    }

    /** 写一行 3 列文本表头 + 指定行数的数据，保证该 sheet 能产出表头候选。 */
    private void writeSheetWithHeaderAndData(Sheet sheet, int dataRows) {
        Row header = sheet.createRow(0);
        header.createCell(0).setCellValue("Part");
        header.createCell(1).setCellValue("Qty");
        header.createCell(2).setCellValue("Note");
        for (int r = 1; r <= dataRows; r++) {
            Row row = sheet.createRow(r);
            row.createCell(0).setCellValue("PN-" + r);
            row.createCell(1).setCellValue(r);
        }
    }

    private byte[] createExcelWithNoUnit() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Part");
            header.createCell(1).setCellValue("Qty");

            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("PN-001");
            data.createCell(1).setCellValue(50);

            return toBytes(wb);
        }
    }

    private byte[] toBytes(Workbook wb) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        wb.write(baos);
        return baos.toByteArray();
    }

    private int countNonEmptyCells(Row row) {
        int count = 0;
        for (int i = 0; i < row.getLastCellNum(); i++) {
            Cell cell = row.getCell(i);
            if (cell != null && cell.getCellType() != CellType.BLANK) count++;
        }
        return count;
    }
}
