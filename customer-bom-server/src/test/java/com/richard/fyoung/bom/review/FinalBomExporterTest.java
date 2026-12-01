package com.richard.fyoung.bom.review;

import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FinalBomExporterTest {

    @Mock BomMatchResultMapper resultMapper;
    @InjectMocks FinalBomExporter exporter;

    private BomMatchResultDO makeResult(int seq, String decision, String matCode) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setId((long) seq);
        r.setJobId(1L);
        r.setSeq(seq);
        r.setCustMaterialNo("CUST-" + seq);
        r.setDescription("desc-" + seq);
        r.setWrapper("0603");
        r.setMpnA("MPN-" + seq);
        r.setMaterialCode(matCode);
        r.setFinalMaterialCode("REJECT".equals(decision) ? null : matCode);
        r.setSource("PARAM");
        r.setScore(BigDecimal.valueOf(90));
        r.setRiskLevel("GREEN");
        r.setReviewDecision(decision);
        r.setReviewerComment("note-" + seq);
        return r;
    }

    @Test
    void export_producesValidExcel_withHeaders() throws Exception {
        when(resultMapper.selectList(any())).thenReturn(List.of(
                makeResult(1, "CONFIRM", "MAT001")));

        byte[] excel = exporter.export(1L);
        assertThat(excel).isNotEmpty();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = wb.getSheet("Final BOM");
            assertThat(sheet).isNotNull();

            Row header = sheet.getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("客户物料编码");
            assertThat(header.getCell(4).getStringCellValue()).isEqualTo("HET物料编码");
        }
    }

    @Test
    void export_confirmedRow_hasMaterialCode() throws Exception {
        when(resultMapper.selectList(any())).thenReturn(List.of(
                makeResult(1, "CONFIRM", "MAT001")));

        byte[] excel = exporter.export(1L);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Row dataRow = wb.getSheet("Final BOM").getRow(1);
            assertThat(dataRow.getCell(4).getStringCellValue()).isEqualTo("MAT001");
        }
    }

    @Test
    void export_rejectedRow_emptyMaterialCode() throws Exception {
        BomMatchResultDO rejected = makeResult(1, "REJECT", "MAT001");
        rejected.setFinalMaterialCode(null);
        when(resultMapper.selectList(any())).thenReturn(List.of(rejected));

        byte[] excel = exporter.export(1L);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Row dataRow = wb.getSheet("Final BOM").getRow(1);
            assertThat(dataRow.getCell(4).getStringCellValue()).isEmpty();
        }
    }

    @Test
    void export_emptyResults_headerOnly() {
        when(resultMapper.selectList(any())).thenReturn(List.of());
        byte[] excel = exporter.export(1L);
        assertThat(excel).isNotEmpty();
    }

    @Test
    void export_commentIncluded() throws Exception {
        when(resultMapper.selectList(any())).thenReturn(List.of(
                makeResult(1, "CONFIRM", "MAT001")));

        byte[] excel = exporter.export(1L);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Row dataRow = wb.getSheet("Final BOM").getRow(1);
            assertThat(dataRow.getCell(9).getStringCellValue()).isEqualTo("note-1");
        }
    }
}
