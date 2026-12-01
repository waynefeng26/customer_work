package com.richard.fyoung.bom.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.*;
import com.richard.fyoung.bom.enhance.HistorySettler;
import com.richard.fyoung.bom.mapper.*;
import com.richard.fyoung.bom.pipeline.StepResult;
import com.richard.fyoung.bom.pipeline.steps.ReviewProcessingStepHandler;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReviewProcessingStepHandlerTest {

    @Mock BomReviewMapper reviewMapper;
    @Mock BomReviewLineMapper reviewLineMapper;
    @Mock BomMatchResultMapper resultMapper;
    @Mock BomJobMapper jobMapper;
    @Mock BomFileMapper fileMapper;
    @Mock HistorySettler historySettler;
    @Mock FinalBomExporter finalBomExporter;
    @Mock AttachmentFileStorage fileStorage;
    @Spy ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks ReviewProcessingStepHandler handler;

    @Captor ArgumentCaptor<BomMatchResultDO> resultCaptor;
    @Captor ArgumentCaptor<BomFileDO> fileCaptor;
    @Captor ArgumentCaptor<BomJobDO> jobCaptor;

    private BomJobDO job;

    @BeforeEach
    void setUp() {
        job = new BomJobDO();
        job.setId(1L);
        job.setJobUuid("job-uuid-001");
        job.setTenantId("T1");
    }

    @Test
    void execute_confirmDecision_setsFinalMaterialCode() throws IOException {
        BomReviewDO review = makeReview(1L, 1L, "PROCESSING");
        when(reviewMapper.selectList(any())).thenReturn(List.of(review));

        BomReviewLineDO line = makeLine(1L, 101L, "CONFIRM", null);
        when(reviewLineMapper.selectList(any())).thenReturn(List.of(line));

        BomMatchResultDO result = makeResult(101L, "MAT001");
        when(resultMapper.selectById(101L)).thenReturn(result);

        when(historySettler.settle(any(), any(), any())).thenReturn(1);
        when(finalBomExporter.export(1L)).thenReturn(new byte[]{1, 2, 3});
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/file.xlsx");

        StepResult sr = handler.execute(job);
        assertThat(sr.getOutcome()).isEqualTo(StepResult.Outcome.SUCCESS);
        assertThat(sr.getNextStatus()).isEqualTo("COMPLETED");

        verify(resultMapper).updateById(resultCaptor.capture());
        BomMatchResultDO captured = resultCaptor.getValue();
        assertThat(captured.getReviewDecision()).isEqualTo("CONFIRM");
        assertThat(captured.getFinalMaterialCode()).isEqualTo("MAT001");
    }

    @Test
    void execute_rejectDecision_clearsFinalCode() throws IOException {
        BomReviewDO review = makeReview(1L, 1L, "PROCESSING");
        when(reviewMapper.selectList(any())).thenReturn(List.of(review));

        BomReviewLineDO line = makeLine(1L, 102L, "REJECT", null);
        when(reviewLineMapper.selectList(any())).thenReturn(List.of(line));

        BomMatchResultDO result = makeResult(102L, "MAT002");
        when(resultMapper.selectById(102L)).thenReturn(result);

        when(historySettler.settle(any(), any(), any())).thenReturn(0);
        when(finalBomExporter.export(1L)).thenReturn(new byte[]{1});
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/f.xlsx");

        handler.execute(job);

        verify(resultMapper).updateById(resultCaptor.capture());
        BomMatchResultDO captured = resultCaptor.getValue();
        assertThat(captured.getReviewDecision()).isEqualTo("REJECT");
        assertThat(captured.getFinalMaterialCode()).isNull();
    }

    @Test
    void execute_specifyDecision_usesSpecifiedCode() throws IOException {
        BomReviewDO review = makeReview(1L, 1L, "PROCESSING");
        when(reviewMapper.selectList(any())).thenReturn(List.of(review));

        BomReviewLineDO line = makeLine(1L, 103L, "SPECIFY", "MAT-NEW");
        when(reviewLineMapper.selectList(any())).thenReturn(List.of(line));

        BomMatchResultDO result = makeResult(103L, "MAT003");
        when(resultMapper.selectById(103L)).thenReturn(result);

        when(historySettler.settle(any(), any(), any())).thenReturn(1);
        when(finalBomExporter.export(1L)).thenReturn(new byte[]{1});
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/f.xlsx");

        handler.execute(job);

        verify(resultMapper).updateById(resultCaptor.capture());
        assertThat(resultCaptor.getValue().getFinalMaterialCode()).isEqualTo("MAT-NEW");
    }

    @Test
    void execute_noReview_returnsFailed() {
        when(reviewMapper.selectList(any())).thenReturn(List.of());

        StepResult sr = handler.execute(job);
        assertThat(sr.getOutcome()).isEqualTo(StepResult.Outcome.FAILED);
    }

    @Test
    void execute_savesFinalFile_andSetsOnJob() throws IOException {
        BomReviewDO review = makeReview(1L, 1L, "PROCESSING");
        when(reviewMapper.selectList(any())).thenReturn(List.of(review));
        when(reviewLineMapper.selectList(any())).thenReturn(List.of());
        when(historySettler.settle(any(), any(), any())).thenReturn(0);
        when(finalBomExporter.export(1L)).thenReturn(new byte[]{1, 2, 3});
        when(fileStorage.store(any(byte[].class), anyString(), anyString())).thenReturn("path/f.xlsx");

        doAnswer(inv -> {
            BomFileDO f = inv.getArgument(0);
            f.setId(99L);
            return 1;
        }).when(fileMapper).insert(any(BomFileDO.class));

        handler.execute(job);

        verify(fileMapper).insert(fileCaptor.capture());
        assertThat(fileCaptor.getValue().getPurpose()).isEqualTo("FINAL_EXPORT");

        verify(jobMapper).updateById(jobCaptor.capture());
        assertThat(jobCaptor.getValue().getFinalFileId()).isEqualTo(99L);
    }

    private BomReviewDO makeReview(Long id, Long jobId, String status) {
        BomReviewDO r = new BomReviewDO();
        r.setId(id);
        r.setJobId(jobId);
        r.setStatus(status);
        r.setReviewerId("reviewer1");
        r.setCreatedAt(LocalDateTime.now());
        return r;
    }

    private BomReviewLineDO makeLine(Long reviewId, Long resultId, String decision, String specCode) {
        BomReviewLineDO l = new BomReviewLineDO();
        l.setReviewId(reviewId);
        l.setResultId(resultId);
        l.setDecision(decision);
        l.setSpecifiedCode(specCode);
        l.setValid(true);
        return l;
    }

    private BomMatchResultDO makeResult(Long id, String matCode) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setId(id);
        r.setJobId(1L);
        r.setMaterialCode(matCode);
        return r;
    }
}
