package com.richard.fyoung.bom.review;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.*;

class ReviewWorkbookImporterTest {

    private final ReviewWorkbookImporter importer = new ReviewWorkbookImporter();

    private byte[] buildExcel(String jobUuid, RowBuilder... rowBuilders) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet(ReviewWorkbookExporter.SHEET_NAME);
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("序号");

            int rowIdx = 1;
            for (RowBuilder rb : rowBuilders) {
                Row row = sheet.createRow(rowIdx++);
                rb.build(row, jobUuid);
            }

            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            wb.write(bos);
            return bos.toByteArray();
        }
    }

    @FunctionalInterface
    interface RowBuilder {
        void build(Row row, String jobUuid);
    }

    private void fillRow(Row row, String jobUuid, String decision, String extRowId,
                         String resultId, String specifiedCode, String comment,
                         String alt2, String alt3) {
        row.createCell(11).setCellValue(alt2 != null ? alt2 : "");
        row.createCell(12).setCellValue(alt3 != null ? alt3 : "");
        row.createCell(13).setCellValue(decision != null ? decision : "");
        row.createCell(14).setCellValue(specifiedCode != null ? specifiedCode : "");
        row.createCell(15).setCellValue(comment != null ? comment : "");
        row.createCell(16).setCellValue(extRowId);
        row.createCell(17).setCellValue(resultId);
        row.createCell(18).setCellValue(jobUuid);
        row.createCell(19).setCellValue("1700000000000");
    }

    @Test
    void importReview_confirmDecision_parsedCorrectly() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "CONFIRM", "ext-1", "101", null, "ok", null, null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.isValid()).isTrue();
        assertThat(result.getValidRows()).isEqualTo(1);
        assertThat(result.getLines()).hasSize(1);
        assertThat(result.getLines().get(0).getDecision()).isEqualTo("CONFIRM");
        assertThat(result.getLines().get(0).getResultId()).isEqualTo(101L);
    }

    @Test
    void importReview_specify_requiresSpecifiedCode() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "SPECIFY", "ext-1", "101", "", null, null, null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.isValid()).isTrue();
        assertThat(result.getInvalidRows()).isEqualTo(1);
        assertThat(result.getWarnings()).anyMatch(w -> w.contains("SPECIFY"));
    }

    @Test
    void importReview_specify_withCode_valid() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "SPECIFY", "ext-1", "101", "MAT-NEW", null, null, null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.getValidRows()).isEqualTo(1);
        assertThat(result.getLines().get(0).getSpecifiedCode()).isEqualTo("MAT-NEW");
    }

    @Test
    void importReview_pick2_copiesAlt2() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "PICK_2", "ext-1", "101", null, null, "ALT2-CODE", null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.getValidRows()).isEqualTo(1);
        assertThat(result.getLines().get(0).getSpecifiedCode()).isEqualTo("ALT2-CODE");
    }

    @Test
    void importReview_pick3_copiesAlt3() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "PICK_3", "ext-1", "101", null, null, null, "ALT3-CODE"));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.getValidRows()).isEqualTo(1);
        assertThat(result.getLines().get(0).getSpecifiedCode()).isEqualTo("ALT3-CODE");
    }

    @Test
    void importReview_pick2_missingAlt2_invalid() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "PICK_2", "ext-1", "101", null, null, "", null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.getInvalidRows()).isEqualTo(1);
        assertThat(result.getWarnings()).anyMatch(w -> w.contains("PICK_2"));
    }

    @Test
    void importReview_wrongJobUuid_rejected() throws Exception {
        byte[] data = buildExcel("job-wrong", (row, uuid) ->
                fillRow(row, uuid, "CONFIRM", "ext-1", "101", null, null, null, null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.isValid()).isFalse();
        assertThat(result.getRejectReason()).contains("jobUuid");
    }

    @Test
    void importReview_emptyDecision_skipped() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "", "ext-1", "101", null, null, null, null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.getSkippedRows()).isEqualTo(1);
        assertThat(result.getLines()).isEmpty();
    }

    @Test
    void importReview_invalidDecision_counted() throws Exception {
        byte[] data = buildExcel("job-1", (row, uuid) ->
                fillRow(row, uuid, "INVALID_DECISION", "ext-1", "101", null, null, null, null));

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.getInvalidRows()).isEqualTo(1);
    }

    @Test
    void importReview_wrongSheet_rejected() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("WrongName");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            wb.write(bos);

            ImportResult result = importer.importReview(
                    new ByteArrayInputStream(bos.toByteArray()), "job-1");
            assertThat(result.isValid()).isFalse();
            assertThat(result.getRejectReason()).contains("Sheet");
        }
    }

    @Test
    void importReview_multipleRows_mixedResults() throws Exception {
        byte[] data = buildExcel("job-1",
                (row, uuid) -> fillRow(row, uuid, "CONFIRM", "ext-1", "101", null, null, null, null),
                (row, uuid) -> fillRow(row, uuid, "REJECT", "ext-2", "102", null, "rejected", null, null),
                (row, uuid) -> fillRow(row, uuid, "", "ext-3", "103", null, null, null, null),
                (row, uuid) -> fillRow(row, uuid, "BOGUS", "ext-4", "104", null, null, null, null)
        );

        ImportResult result = importer.importReview(new ByteArrayInputStream(data), "job-1");
        assertThat(result.isValid()).isTrue();
        assertThat(result.getValidRows()).isEqualTo(2);  // CONFIRM + REJECT
        assertThat(result.getSkippedRows()).isEqualTo(1); // empty decision
        assertThat(result.getInvalidRows()).isEqualTo(1); // BOGUS
        assertThat(result.getTotalRows()).isEqualTo(4);
    }
}
