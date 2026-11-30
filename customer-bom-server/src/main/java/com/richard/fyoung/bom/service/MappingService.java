package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.dto.CreateBomRequest;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MappingService {

    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final BomColumnProfileMapper profileMapper;
    private final BomJobStateMachine stateMachine;
    private final BomTaskQueue taskQueue;
    private final ExcelConvertService excelConvertService;
    private final BomServiceClient bomServiceClient;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;
    private final AttachmentFileStorage fileStorage;

    /**
     * 获取任务的列映射信息（供页面展示）。
     */
    public Map<String, Object> getMappingInfo(String jobUuid) throws JsonProcessingException {
        BomJobDO job = findJob(jobUuid);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", job.getStatus());
        result.put("columnMapping", job.getColumnMapping() != null
            ? objectMapper.readValue(job.getColumnMapping(), new TypeReference<Map<String, String>>() {})
            : null);
        if (job.getProgress() != null) {
            Map<String, Object> progress = objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
            result.put("sheets", progress.get("sheets"));
            result.put("headerCandidates", progress.get("headerCandidates"));
            result.put("columnMappingInfo", progress.get("columnMapping"));
        }
        return result;
    }

    /**
     * 确认列映射，触发格式转换和匹配服务调用，投递 MATCHING_DET 步骤。
     *
     * <p>V3 编排流程：
     * 1. 更新 job 的列映射
     * 2. ExcelConvertService.convert() 生成标准 Excel
     * 3. 上传标准 Excel 到 MinIO → 获取 fileUrl
     * 4. BomServiceClient.createCustomerBom({ importFilePath: fileUrl }) 触发匹配
     * 5. 存储 bomId 到 job.extJobId
     * 6. 状态转换 → MATCHING_DET 并投递任务</p>
     */
    @Transactional
    public void confirmMapping(String jobUuid, ConfirmMappingRequest request) throws Exception {
        BomJobDO job = findJob(jobUuid);
        if (!"MAPPING_PENDING".equals(job.getStatus())) {
            throw new IllegalStateException("任务状态不允许确认映射: " + job.getStatus());
        }

        // 1. 更新 job
        job.setHeaderRow(request.getHeaderRow());
        job.setDataStartRow(request.getDataStartRow());
        job.setColumnMapping(objectMapper.writeValueAsString(request.getMappings()));
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        // 2. 格式转换：生成标准模板 Excel
        BomFileDO sourceFile = fileMapper.selectById(job.getSourceFileId());
        byte[] sourceBytes = fileStorage.read(sourceFile.getStoragePath());
        InputStream sourceStream = new ByteArrayInputStream(sourceBytes);

        ColumnMappingResult colMapping = new ColumnMappingResult();
        colMapping.setMapping(request.getMappings());
        colMapping.setHeaderRow(request.getHeaderRow());
        colMapping.setSource(ColumnMappingResult.MappingSource.MANUAL);

        byte[] standardExcel = excelConvertService.convert(
            sourceStream, sourceFile.getOriginalName(), colMapping);

        // 3. 上传标准 Excel 到 MinIO
        String standardObjectKey = "bom/standard/" + job.getJobUuid() + "/standard.xlsx";
        fileStorage.storeAt(standardObjectKey, standardExcel);

        // 构造匹配服务可下载的 URL
        String fileUrl = bomProperties.getMinioPublicUrl() + "/" + standardObjectKey;

        // 4. 调用匹配服务
        CreateBomRequest bomRequest = CreateBomRequest.builder()
            .custId(job.getCustomerCode())
            .projectNo(job.getProjectNo())
            .importFilePath(fileUrl)
            .transformTemplateId(bomProperties.getTransformTemplateId())
            .dept(job.getOwnerDept())
            .build();
        String bomId = bomServiceClient.createCustomerBom(bomRequest);

        // 5. 存储 bomId
        job.setExtJobId(bomId);
        job.setExtStatus("RUNNING");
        job.setExtResultSynced(false);
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        // 6. 保存为客户模板
        if (request.isSaveProfile()) {
            saveProfile(job, request);
        }

        // 7. 状态转换: MAPPING_PENDING → MATCHING_DET
        stateMachine.transition(job.getId(), "MATCHING_DET");
        taskQueue.enqueue(job.getId(), "STEP", "MATCHING_DET", "{}");

        log.info("job {} mapping confirmed, bomId={}, proceeding to MATCHING_DET", jobUuid, bomId);
    }

    private void saveProfile(BomJobDO job, ConfirmMappingRequest request) throws JsonProcessingException {
        String headerSig = sha1(objectMapper.writeValueAsString(request.getMappings().keySet()));

        BomColumnProfileDO profile = new BomColumnProfileDO();
        profile.setTenantId(job.getTenantId());
        profile.setCustomerCode(job.getCustomerCode());
        profile.setProfileName(job.getCustomerCode() + "-auto");
        profile.setHeaderSignature(headerSig);
        profile.setMapping(objectMapper.writeValueAsString(request.getMappings()));
        profile.setAutoConfirm(request.isAutoConfirmNextTime());
        profile.setSource("AGENT");
        profile.setCreatedBy(StpUtil.getLoginIdAsString());
        profile.setCreatedAt(LocalDateTime.now());
        profile.setUpdatedAt(LocalDateTime.now());

        profileMapper.insert(profile);
        log.info("saved column profile for customer {}", job.getCustomerCode());
    }

    private BomJobDO findJob(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
            new LambdaQueryWrapper<BomJobDO>()
                .eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) throw new IllegalArgumentException("任务不存在: " + jobUuid);
        return job;
    }

    private String sha1(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
