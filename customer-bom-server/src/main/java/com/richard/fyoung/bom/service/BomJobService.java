package com.richard.fyoung.bom.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomAgentJobExecutor;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BomJobService {

    private final BomFileMapper fileMapper;
    private final BomJobMapper jobMapper;
    private final BomAgentJobExecutor agentJobExecutor;
    private final BomProperties properties;
    private final ObjectMapper objectMapper;
    private final AttachmentFileStorage fileStorage;

    /**
     * 上传文件到 MinIO，创建 bom_file 记录，返回 fileUuid。
     */
    public String uploadFile(MultipartFile file) throws IOException {
        if (file.isEmpty()) throw new IllegalArgumentException("文件为空");
        if (file.getSize() > properties.getMaxFileSizeBytes()) {
            throw new IllegalArgumentException("文件超出大小限制: " + file.getSize());
        }

        byte[] bytes = file.getBytes();
        String sha256 = sha256(bytes);
        String fileUuid = UUID.randomUUID().toString();

        // 上传到 MinIO
        String ext = extractExtension(file.getOriginalFilename());
        String storagePath = fileStorage.store(bytes, fileUuid, ext);

        BomFileDO fileDO = new BomFileDO();
        fileDO.setFileUuid(fileUuid);
        fileDO.setPurpose("SOURCE");
        fileDO.setOriginalName(file.getOriginalFilename());
        fileDO.setStoragePath(storagePath);
        fileDO.setSizeBytes(file.getSize());
        fileDO.setSha256(sha256);
        fileDO.setUploadedBy(StpUtil.getLoginIdAsString());
        fileDO.setCreatedAt(LocalDateTime.now());
        fileMapper.insert(fileDO);

        log.info("file uploaded: uuid={}, name={}, size={}", fileUuid, file.getOriginalFilename(), file.getSize());
        return fileUuid;
    }

    /**
     * 创建转换任务，投递 PARSING 步骤到任务队列。
     */
    @Transactional
    public String createJob(String fileUuid, CreateJobRequest request) throws JsonProcessingException {
        BomFileDO file = fileMapper.selectOne(
            new LambdaQueryWrapper<BomFileDO>()
                .eq(BomFileDO::getFileUuid, fileUuid));
        if (file == null) throw new IllegalArgumentException("文件不存在: " + fileUuid);

        String jobUuid = UUID.randomUUID().toString();
        BomJobDO job = new BomJobDO();
        job.setJobUuid(jobUuid);
        job.setTenantId(getTenantId());
        job.setOwnerId(StpUtil.getLoginIdAsString());
        job.setOwnerDept(request.getOptions().getDept());
        job.setCustomerCode(request.getCustomerCode());
        job.setProjectNo(request.getProjectNo());
        job.setBomType(request.getBomType());
        job.setSourceFileId(file.getId());
        job.setOptions(objectMapper.writeValueAsString(request.getOptions()));
        job.setStatus("CREATED");
        job.setProgress("{}");
        job.setStats("{}");
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.insert(job);

        // Agent 驱动：异步启动 BOM 转换 Agent（替代原 TaskQueue + WorkerScheduler）
        // Agent 按 SOP 自主编排工具调用，从步骤 1（解析文件）开始
        String tenantId = getTenantId();
        agentJobExecutor.executeAsync(job.getId(), tenantId);

        log.info("job created: uuid={}, customer={}, file={}",
            jobUuid, request.getCustomerCode(), fileUuid);
        return jobUuid;
    }

    /**
     * 用户确认列映射后，继续执行 BOM 转换。
     *
     * <p>重构前：由 MappingService 更新 job 状态为 MATCHING_DET，
     * 然后投递 MATCHING_DET Task 到队列。</p>
     *
     * <p>重构后：直接恢复 Agent 执行，Agent 按 SOP 从步骤 2 继续。</p>
     */
    public void confirmMappingAndResume(Long jobId) {
        BomJobDO job = jobMapper.selectOne(
            new LambdaQueryWrapper<BomJobDO>()
                .eq(BomJobDO::getId, jobId));
        if (job == null) throw new IllegalArgumentException("任务不存在: " + jobId);
        if (!"MAPPING_PENDING".equals(job.getStatus())) {
            throw new IllegalStateException("任务状态不允许确认映射: " + job.getStatus());
        }
        String tenantId = getTenantId();
        agentJobExecutor.resumeAfterMappingConfirm(jobId, tenantId);
    }

    private String getTenantId() {
        try {
            Object tenantId = StpUtil.getExtra("tenantId");
            return tenantId != null ? tenantId.toString() : "default";
        } catch (Exception e) {
            return "default";
        }
    }

    private String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    private String extractExtension(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot + 1).toLowerCase() : "";
    }
}
