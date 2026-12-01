package com.richard.fyoung.bom.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomReviewLineDO;
import com.richard.fyoung.bom.mapper.*;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import com.richard.fyoung.bom.service.ReviewService;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReviewServiceTest {

    @Mock ReviewWorkbookExporter exporter;
    @Mock ReviewWorkbookImporter importer;
    @Mock AttachmentFileStorage fileStorage;
    @Mock BomJobMapper jobMapper;
    @Mock BomFileMapper fileMapper;
    @Mock BomReviewMapper reviewMapper;
    @Mock BomReviewLineMapper reviewLineMapper;
    @Mock BomJobStateMachine stateMachine;
    @Mock BomTaskQueue taskQueue;
    @Spy ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks ReviewService reviewService;

    private BomJobDO job;

    @BeforeEach
    void setUp() {
        job = new BomJobDO();
        job.setId(1L);
        job.setJobUuid("job-001");
        job.setTenantId("T1");
        job.setStatus("REVIEW_READY");
    }

    @Test
    void exportReviewFile_reviewReady_returnsExcel() throws IOException {
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(exporter.export(1L, "job-001")).thenReturn(new byte[]{1, 2, 3});
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/r.xlsx");

        byte[] result = reviewService.exportReviewFile("job-001");
        assertThat(result).isEqualTo(new byte[]{1, 2, 3});
    }

    @Test
    void exportReviewFile_wrongStatus_throws() {
        job.setStatus("PARSING");
        when(jobMapper.selectOne(any())).thenReturn(job);

        assertThatThrownBy(() -> reviewService.exportReviewFile("job-001"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PARSING");
    }

    @Test
    void uploadReview_valid_createsReviewAndTransitions() throws Exception {
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/u.xlsx");

        BomReviewLineDO line = new BomReviewLineDO();
        line.setDecision("CONFIRM");
        line.setResultId(101L);
        line.setValid(true);
        ImportResult ir = ImportResult.builder()
                .valid(true).lines(List.of(line))
                .totalRows(1).validRows(1).invalidRows(0).skippedRows(0)
                .warnings(List.of()).build();
        when(importer.importReview(any(), eq("job-001"))).thenReturn(ir);

        MockMultipartFile mf = new MockMultipartFile("file", "review.xlsx",
                "application/octet-stream", new byte[]{1, 2, 3});

        Map<String, Object> result = reviewService.uploadReview("job-001", mf, "reviewer-1");
        assertThat(result.get("success")).isEqualTo(true);

        verify(stateMachine).transition(1L, "REVIEW_PROCESSING");
        verify(taskQueue).enqueue(eq(1L), eq("STEP"), eq("REVIEW_PROCESSING"), eq("{}"));
    }

    @Test
    void uploadReview_invalidImport_returnsFalse() throws Exception {
        when(jobMapper.selectOne(any())).thenReturn(job);
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/u.xlsx");

        ImportResult ir = ImportResult.builder()
                .valid(false).rejectReason("jobUuid不匹配")
                .lines(List.of()).warnings(List.of()).build();
        when(importer.importReview(any(), eq("job-001"))).thenReturn(ir);

        MockMultipartFile mf = new MockMultipartFile("file", "review.xlsx",
                "application/octet-stream", new byte[]{1});

        Map<String, Object> result = reviewService.uploadReview("job-001", mf, "r1");
        assertThat(result.get("success")).isEqualTo(false);

        verify(stateMachine, never()).transition(anyLong(), anyString());
    }

    @Test
    void downloadFinalFile_completed_returnsBytes() throws IOException {
        job.setStatus("COMPLETED");
        job.setFinalFileId(10L);
        when(jobMapper.selectOne(any())).thenReturn(job);

        BomFileDO fileDO = new BomFileDO();
        fileDO.setStoragePath("path/final.xlsx");
        when(fileMapper.selectById(10L)).thenReturn(fileDO);
        when(fileStorage.read("path/final.xlsx")).thenReturn(new byte[]{1, 2});

        byte[] result = reviewService.downloadFinalFile("job-001");
        assertThat(result).isEqualTo(new byte[]{1, 2});
    }

    @Test
    void downloadFinalFile_notCompleted_throws() {
        when(jobMapper.selectOne(any())).thenReturn(job);

        assertThatThrownBy(() -> reviewService.downloadFinalFile("job-001"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void downloadFinalFile_noFinalFileId_throws() {
        job.setStatus("COMPLETED");
        job.setFinalFileId(null);
        when(jobMapper.selectOne(any())).thenReturn(job);

        assertThatThrownBy(() -> reviewService.downloadFinalFile("job-001"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("尚未生成");
    }
}
