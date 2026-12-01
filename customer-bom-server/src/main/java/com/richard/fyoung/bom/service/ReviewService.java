package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomReviewDO;
import com.richard.fyoung.bom.domain.entity.BomReviewLineDO;
import com.richard.fyoung.bom.domain.enums.FilePurpose;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomReviewLineMapper;
import com.richard.fyoung.bom.mapper.BomReviewMapper;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import com.richard.fyoung.bom.review.ImportResult;
import com.richard.fyoung.bom.review.ReviewWorkbookExporter;
import com.richard.fyoung.bom.review.ReviewWorkbookImporter;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 审核业务编排：协调 Controller → Exporter/Importer → 存储 → 状态机。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewService {

    private final ReviewWorkbookExporter exporter;
    private final ReviewWorkbookImporter importer;
    private final AttachmentFileStorage fileStorage;
    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final BomReviewMapper reviewMapper;
    private final BomReviewLineMapper reviewLineMapper;
    private final BomJobStateMachine stateMachine;
    private final BomTaskQueue taskQueue;
    private final ObjectMapper objectMapper;

    private static final Set<String> EXPORT_ALLOWED = Set.of("REVIEW_READY", "REVIEW_PROCESSING", "COMPLETED");

    /**
     * 导出审核工作簿 Excel。
     */
    public byte[] exportReviewFile(String jobUuid) {
        BomJobDO job = findJobByUuid(jobUuid);
        assertStatus(job, EXPORT_ALLOWED);

        byte[] excel = exporter.export(job.getId(), job.getJobUuid());

        try {
            BomFileDO file = saveBytes(excel, job, FilePurpose.REVIEW_EXPORT, "review.xlsx");
            job.setReviewFileId(file.getId());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
        } catch (IOException e) {
            log.warn("Failed to persist review file to storage, returning in-memory", e);
        }

        return excel;
    }

    /**
     * 上传审核结果 Excel。
     *
     * @return 操作结果（success, reviewId, summary 等）
     */
    @Transactional
    public Map<String, Object> uploadReview(String jobUuid, MultipartFile file, String reviewerId) {
        BomJobDO job = findJobByUuid(jobUuid);
        assertStatus(job, Set.of("REVIEW_READY"));

        // 保存上传文件
        BomFileDO uploadFile;
        try {
            uploadFile = saveMultipart(file, job, FilePurpose.REVIEW_UPLOAD);
        } catch (IOException e) {
            return Map.of("success", false, "reason", "文件保存失败: " + e.getMessage());
        }

        // 解析 + 校验
        ImportResult result;
        try {
            result = importer.importReview(file.getInputStream(), jobUuid);
        } catch (IOException e) {
            return Map.of("success", false, "reason", "文件读取失败: " + e.getMessage());
        }

        if (!result.isValid()) {
            return Map.of("success", false, "reason", result.getRejectReason());
        }

        // 写入 bom_review
        BomReviewDO review = new BomReviewDO();
        review.setTenantId(job.getTenantId());
        review.setJobId(job.getId());
        review.setUploadFileId(uploadFile.getId());
        review.setReviewerId(reviewerId);
        review.setStatus("PROCESSING");
        try {
            review.setSummary(objectMapper.writeValueAsString(result.summary()));
        } catch (Exception e) {
            review.setSummary("{}");
        }
        review.setCreatedAt(LocalDateTime.now());
        reviewMapper.insert(review);

        // 写入 bom_review_line
        for (BomReviewLineDO line : result.getLines()) {
            line.setTenantId(job.getTenantId());
            line.setReviewId(review.getId());
            reviewLineMapper.insert(line);
        }

        // 推进状态机
        stateMachine.transition(job.getId(), "REVIEW_PROCESSING");
        taskQueue.enqueue(job.getId(), "STEP", "REVIEW_PROCESSING", "{}");

        log.info("Review uploaded for job {}: {} valid, {} invalid, {} skipped",
                jobUuid, result.getValidRows(), result.getInvalidRows(), result.getSkippedRows());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("reviewId", review.getId());
        response.putAll(result.summary());
        return response;
    }

    /**
     * 下载最终 BOM Excel。
     */
    public byte[] downloadFinalFile(String jobUuid) {
        BomJobDO job = findJobByUuid(jobUuid);
        assertStatus(job, Set.of("COMPLETED"));

        if (job.getFinalFileId() == null) {
            throw new IllegalStateException("最终 BOM 文件尚未生成");
        }
        BomFileDO file = fileMapper.selectById(job.getFinalFileId());
        if (file == null) {
            throw new IllegalStateException("最终 BOM 文件记录不存在");
        }

        try {
            return fileStorage.read(file.getStoragePath());
        } catch (IOException e) {
            throw new RuntimeException("读取最终 BOM 文件失败", e);
        }
    }

    BomJobDO findJobByUuid(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
                new LambdaQueryWrapper<BomJobDO>()
                        .eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) {
            throw new IllegalArgumentException("任务不存在: " + jobUuid);
        }
        return job;
    }

    private void assertStatus(BomJobDO job, Set<String> allowed) {
        if (!allowed.contains(job.getStatus())) {
            throw new IllegalStateException(
                    "任务状态不允许此操作: " + job.getStatus() + " (允许: " + allowed + ")");
        }
    }

    private BomFileDO saveBytes(byte[] data, BomJobDO job, FilePurpose purpose, String filename)
            throws IOException {
        String fileUuid = UUID.randomUUID().toString();
        String ext = filename.contains(".") ? filename.substring(filename.lastIndexOf('.') + 1) : "xlsx";
        String storagePath = fileStorage.store(data, fileUuid, ext);

        BomFileDO file = new BomFileDO();
        file.setTenantId(job.getTenantId());
        file.setFileUuid(fileUuid);
        file.setPurpose(purpose.name());
        file.setOriginalName(filename);
        file.setStoragePath(storagePath);
        file.setSizeBytes((long) data.length);
        file.setSha256("");
        file.setUploadedBy("system");
        file.setCreatedAt(LocalDateTime.now());
        fileMapper.insert(file);
        return file;
    }

    private BomFileDO saveMultipart(MultipartFile mf, BomJobDO job, FilePurpose purpose)
            throws IOException {
        byte[] data = mf.getBytes();
        return saveBytes(data, job, purpose,
                mf.getOriginalFilename() != null ? mf.getOriginalFilename() : "review_upload.xlsx");
    }
}
