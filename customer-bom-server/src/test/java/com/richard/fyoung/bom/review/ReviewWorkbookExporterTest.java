package com.richard.fyoung.bom.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReviewWorkbookExporterTest {

    @Mock BomMatchResultMapper resultMapper;
    @Spy ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks ReviewWorkbookExporter exporter;

    private static final Long JOB_ID = 100L;
    private static final String JOB_UUID = "test-uuid-001";

    private BomMatchResultDO makeResult(int seq, String risk, String custNo, String matCode) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setId((long) seq);
        r.setJobId(JOB_ID);
        r.setSeq(seq);
        r.setRiskLevel(risk);
        r.setCustMaterialNo(custNo);
        r.setMaterialCode(matCode);
        r.setDescription("desc-" + seq);
        r.setWrapper("0603");
        r.setMpnA("MPN-" + seq);
        r.setSource("PARAM");
        r.setScore(BigDecimal.valueOf(85));
        r.setReasonText("reason-" + seq);
        r.setCrossCheckStatus("PASS");
        r.setExtRowId("ext-" + seq);
        r.setAltCandidates("[\"ALT1-" + seq + "\",\"ALT2-" + seq + "\"]");
        return r;
    }

    @BeforeEach
    void setUp() {
        when(resultMapper.selectList(any())).thenReturn(List.of(
                makeResult(1, "RED", "CUST001", "MAT001"),
                makeResult(2, "GREEN", "CUST002", "MAT002"),
                makeResult(3, "YELLOW", "CUST003", "MAT003")
        ));
    }

    @Test
    void export_producesValidExcel_withCorrectHeaders() throws Exception {
        byte[] excel = exporter.export(JOB_ID, JOB_UUID);
        assertThat(excel).isNotEmpty();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = wb.getSheet(ReviewWorkbookExporter.SHEET_NAME);
            assertThat(sheet).isNotNull();

            Row header = sheet.getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("序号");
            assertThat(header.getCell(13).getStringCellValue()).isEqualTo("审核决策");
            assertThat(header.getCell(16).getStringCellValue()).isEqualTo("extRowId");
        }
    }

    @Test
    void export_sortsByRiskThenSeq() throws Exception {
        byte[] excel = exporter.export(JOB_ID, JOB_UUID);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = wb.getSheet(ReviewWorkbookExporter.SHEET_NAME);
            // RED (seq 1) → YELLOW (seq 3) → GREEN (seq 2)
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("CUST001");
            assertThat(sheet.getRow(2).getCell(1).getStringCellValue()).isEqualTo("CUST003");
            assertThat(sheet.getRow(3).getCell(1).getStringCellValue()).isEqualTo("CUST002");
        }
    }

    @Test
    void export_writesHiddenColumns() throws Exception {
        byte[] excel = exporter.export(JOB_ID, JOB_UUID);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = wb.getSheet(ReviewWorkbookExporter.SHEET_NAME);
            // Hidden columns Q~T at index 16-19
            Row dataRow = sheet.getRow(1);
            assertThat(dataRow.getCell(18).getStringCellValue()).isEqualTo(JOB_UUID);
            assertThat(dataRow.getCell(19).getStringCellValue()).isNotEmpty(); // version
        }
    }

    @Test
    void export_hidesColumns16to19() throws Exception {
        byte[] excel = exporter.export(JOB_ID, JOB_UUID);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = wb.getSheet(ReviewWorkbookExporter.SHEET_NAME);
            assertThat(sheet.isColumnHidden(16)).isTrue();
            assertThat(sheet.isColumnHidden(17)).isTrue();
            assertThat(sheet.isColumnHidden(18)).isTrue();
            assertThat(sheet.isColumnHidden(19)).isTrue();
            assertThat(sheet.isColumnHidden(15)).isFalse();
        }
    }

    @Test
    void export_writesAltCandidates() throws Exception {
        byte[] excel = exporter.export(JOB_ID, JOB_UUID);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = wb.getSheet(ReviewWorkbookExporter.SHEET_NAME);
            Row row = sheet.getRow(1);
            assertThat(row.getCell(11).getStringCellValue()).isEqualTo("ALT1-1");
            assertThat(row.getCell(12).getStringCellValue()).isEqualTo("ALT2-1");
        }
    }

    @Test
    void export_emptyResults_producesHeaderOnly() {
        when(resultMapper.selectList(any())).thenReturn(List.of());
        byte[] excel = exporter.export(JOB_ID, JOB_UUID);
        assertThat(excel).isNotEmpty();
    }
}
