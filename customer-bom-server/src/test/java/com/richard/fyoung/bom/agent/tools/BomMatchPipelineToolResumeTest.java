package com.richard.fyoung.bom.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.BomServiceException;
import com.richard.fyoung.bom.client.dto.BomStatusResponse;
import com.richard.fyoung.bom.client.dto.CreateBomRequest;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.enums.ErrorKind;
import com.richard.fyoung.bom.enhance.MpnNormEnhancer;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.service.JobFailureService;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.ResourceAccessException;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * run_deterministic_match 的失败与续跑（纯 Mockito，不起 Spring / 数据库）。
 * 重点：失败落 FAILED 并带上类型；续跑时复用 / 重建匹配服务侧记录；文件走 jeecg 上传接口。
 */
class BomMatchPipelineToolResumeTest {

    private static final String FILE_URL = "http://10.16.9.97/hip-bucket/temp/bom_standard_x_1.xlsx";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ExcelConvertService excelConvertService;
    private BomServiceClient client;
    private BomJobMapper jobMapper;
    private BomFileMapper fileMapper;
    private BomMatchResultMapper resultMapper;
    private AttachmentFileStorage fileStorage;
    private JobFailureService failureService;
    private BomMatchPipelineTool tool;
    private BomJobDO job;

    @BeforeAll
    static void initLambdaCache() {
        // 纯 Mockito 下 LambdaUpdateWrapper 需要实体的 TableInfo 才能解析方法引用
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), BomJobDO.class);
    }

    @BeforeEach
    void setUp() throws Exception {
        excelConvertService = mock(ExcelConvertService.class);
        client = mock(BomServiceClient.class);
        jobMapper = mock(BomJobMapper.class);
        fileMapper = mock(BomFileMapper.class);
        resultMapper = mock(BomMatchResultMapper.class);
        fileStorage = mock(AttachmentFileStorage.class);
        BomProperties props = new BomProperties();
        failureService = spy(new JobFailureService(jobMapper, props, objectMapper));
        // 条件更新（FAILED → 入口状态）按"命中 1 行"处理
        when(jobMapper.update(any(), any())).thenReturn(1);

        tool = new BomMatchPipelineTool(excelConvertService, client, jobMapper, fileMapper, resultMapper,
            mock(MpnNormEnhancer.class), props, fileStorage, objectMapper, failureService);

        job = new BomJobDO();
        job.setId(7L);
        job.setJobUuid("job-uuid-1");
        job.setCustomerCode("600001");
        job.setProjectNo("P1");
        job.setSourceFileId(3L);
        job.setHeaderRow(0);
        job.setStatus("MAPPING");
        job.setColumnMapping("{\"客户物料编码\":\"cust_material_no\"}");
        job.setOptions("{}");
        job.setExtResultSynced(false);
        job.setUpdatedAt(LocalDateTime.now());
        when(jobMapper.selectById(7L)).thenReturn(job);

        BomFileDO file = new BomFileDO();
        file.setStoragePath("bom/source/a.xlsx");
        file.setOriginalName("a.xlsx");
        when(fileMapper.selectById(3L)).thenReturn(file);
        when(fileStorage.read(anyString())).thenReturn(new byte[] {1});
        when(excelConvertService.convert(any(InputStream.class), anyString(), any(ColumnMappingResult.class)))
            .thenReturn(new byte[] {9, 9});
        when(client.uploadTempFile(anyString(), any())).thenReturn(FILE_URL);
    }

    private JsonNode run() throws Exception {
        return objectMapper.readTree(tool.runDeterministicMatch(7L));
    }

    private static BomStatusResponse remote(int transformHrtBom, String importNo) {
        BomStatusResponse r = new BomStatusResponse();
        r.setTransformHrtBom(transformHrtBom);
        r.setImportNo(importNo);
        return r;
    }

    @Test
    void firstRun_uploadsViaJeecg_preassignsId_andPersistsItBeforeAdd() throws Exception {
        // 记录每次 updateById 落库时的 extJobId，用来证明"调用 add 之前 id 已经落库"
        java.util.List<String> persistedExtIds = new java.util.ArrayList<>();
        when(jobMapper.updateById(any(BomJobDO.class))).thenAnswer(inv -> {
            persistedExtIds.add(((BomJobDO) inv.getArgument(0)).getExtJobId());
            return 1;
        });
        java.util.concurrent.atomic.AtomicBoolean persistedBeforeAdd = new java.util.concurrent.atomic.AtomicBoolean();
        when(client.createCustomerBom(any())).thenAnswer(inv -> {
            String id = ((CreateBomRequest) inv.getArgument(0)).getId();
            persistedBeforeAdd.set(persistedExtIds.contains(id));
            return id;
        });
        when(client.getConvertStatus(anyString())).thenReturn(remote(0, "IMP1"));

        JsonNode result = run();

        assertTrue(result.get("success").asBoolean(), result.toString());
        ArgumentCaptor<CreateBomRequest> req = ArgumentCaptor.forClass(CreateBomRequest.class);
        verify(client).createCustomerBom(req.capture());
        assertEquals(FILE_URL, req.getValue().getImportFilePath(), "importFilePath 必须是 jeecg 上传接口返回的地址");
        assertTrue(req.getValue().getId().matches("[0-9a-f]{32}"));
        assertEquals(req.getValue().getId(), job.getExtJobId());
        verify(fileStorage, never()).storeAt(anyString(), any());
        assertTrue(persistedBeforeAdd.get(), "预分配的 id 必须先落库再调用 add");
    }

    @Test
    void uploadFails_networkError_marksFailedRetryable_andKeepsNothingRemote() throws Exception {
        when(client.uploadTempFile(anyString(), any())).thenThrow(new ResourceAccessException("connect timed out"));

        JsonNode result = run();

        assertFalse(result.get("success").asBoolean());
        assertEquals("RETRYABLE", result.get("errorKind").asText());
        assertEquals("MATCHING_DET", result.get("failedStep").asText());
        assertTrue(result.get("nextAction").asText().contains("run_deterministic_match"));
        verify(failureService).fail(eq(job), eq("MATCHING_DET"), eq(ErrorKind.RETRYABLE), anyString(), eq(false));
        verify(client, never()).createCustomerBom(any());
        assertNull(job.getExtJobId());
    }

    @Test
    void addRejectedByDownstream_clearsExtJobId_andClassifiesNeedsFix() throws Exception {
        when(client.createCustomerBom(any()))
            .thenThrow(new BomServiceException("createCustomerBom failed: 导入数据格式错误：缺少制造商列", 200, "{}"));

        JsonNode result = run();

        assertEquals("NEEDS_FIX", result.get("errorKind").asText());
        assertNull(job.getExtJobId(), "下游明确拒绝时不应保留预分配的 id");
    }

    @Test
    void addTimesOut_keepsPreassignedId_forReconciliationOnResume() throws Exception {
        when(client.createCustomerBom(any())).thenThrow(new ResourceAccessException("Read timed out"));

        JsonNode result = run();

        assertEquals("RETRYABLE", result.get("errorKind").asText());
        assertNotNull(job.getExtJobId(), "无响应时不知道下游是否已落库，必须保留 id 供续跑核实");
    }

    @Test
    void resume_remoteRecordStillValid_reusesItWithoutUploadOrAdd() throws Exception {
        job.setStatus("FAILED");
        job.setFailedStep("MATCHING_DET");
        job.setErrorKind("RETRYABLE");
        job.setRetryCount(0);
        job.setExtJobId("existing-bom");
        when(client.findConvertStatus("existing-bom")).thenReturn(Optional.of(remote(1, null)));
        when(client.getConvertStatus("existing-bom")).thenReturn(remote(0, "IMP2"));

        JsonNode result = run();

        assertTrue(result.get("success").asBoolean(), result.toString());
        verify(client, never()).uploadTempFile(anyString(), any());
        verify(client, never()).createCustomerBom(any());
        assertEquals(1, job.getRetryCount());
    }

    @Test
    void resume_remoteRecordMissing_recreatesWithNewId() throws Exception {
        job.setStatus("FAILED");
        job.setFailedStep("MATCHING_DET");
        job.setErrorKind("RETRYABLE");
        job.setRetryCount(0);
        job.setExtJobId("ghost-bom");
        when(client.findConvertStatus("ghost-bom")).thenReturn(Optional.empty());
        when(client.createCustomerBom(any())).thenAnswer(inv -> ((CreateBomRequest) inv.getArgument(0)).getId());
        when(client.getConvertStatus(anyString())).thenReturn(remote(0, "IMP3"));

        JsonNode result = run();

        assertTrue(result.get("success").asBoolean(), result.toString());
        verify(client).uploadTempFile(anyString(), any());
        ArgumentCaptor<CreateBomRequest> req = ArgumentCaptor.forClass(CreateBomRequest.class);
        verify(client).createCustomerBom(req.capture());
        assertNotEquals("ghost-bom", req.getValue().getId());
        assertEquals(req.getValue().getId(), job.getExtJobId());
    }

    @Test
    void resume_remoteRecordFailed_recreates() throws Exception {
        job.setStatus("FAILED");
        job.setFailedStep("MATCHING_DET");
        job.setErrorKind("NEEDS_FIX");
        job.setRetryCount(1);
        job.setExtJobId("bad-bom");
        when(client.findConvertStatus("bad-bom")).thenReturn(Optional.of(remote(2, null)));
        when(client.createCustomerBom(any())).thenAnswer(inv -> ((CreateBomRequest) inv.getArgument(0)).getId());
        when(client.getConvertStatus(anyString())).thenReturn(remote(0, "IMP4"));

        run();

        verify(client).createCustomerBom(any());
        assertNotEquals("bad-bom", job.getExtJobId());
    }

    @Test
    void remoteConversionFails_marksNeedsFix_andClearsExtJobId() throws Exception {
        when(client.createCustomerBom(any())).thenAnswer(inv -> ((CreateBomRequest) inv.getArgument(0)).getId());
        when(client.getConvertStatus(anyString())).thenReturn(remote(2, null));

        JsonNode result = run();

        assertEquals("NEEDS_FIX", result.get("errorKind").asText());
        verify(failureService).fail(eq(job), eq("MATCHING_DET"), eq(ErrorKind.NEEDS_FIX), anyString(), eq(true));
    }

    @Test
    void preconditionFailure_doesNotMarkFailed() throws Exception {
        job.setStatus("CREATED");

        JsonNode result = run();

        assertFalse(result.get("success").asBoolean());
        verify(failureService, never()).fail(any(), anyString(), any(), anyString(), anyBoolean());
        verify(client, never()).uploadTempFile(anyString(), any());
    }

    @Test
    void failedAtOtherStep_cannotRunMatch() throws Exception {
        job.setStatus("FAILED");
        job.setFailedStep("PARSING");
        job.setErrorKind("RETRYABLE");

        JsonNode result = run();

        assertFalse(result.get("success").asBoolean());
        assertTrue(result.get("error").asText().contains("PARSING"));
        verify(client, never()).uploadTempFile(anyString(), any());
    }
}
