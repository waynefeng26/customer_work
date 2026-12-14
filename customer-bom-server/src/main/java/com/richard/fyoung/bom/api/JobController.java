package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.domain.dto.JobDetailResponse;
import com.richard.fyoung.bom.domain.dto.JobFormOptions;
import com.richard.fyoung.bom.service.BomJobService;
import com.richard.fyoung.bom.service.JobQueryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 转换任务接口。 */
@Slf4j
@RestController
@RequestMapping("/api/bom/jobs")
@RequiredArgsConstructor
public class JobController {

    private final BomJobService bomJobService;
    private final JobQueryService jobQueryService;

    /**
     * "新建任务"表单的下拉选项与默认值：所属部门（2=10-传统家电 / 1=20-汽车电子）、物料状态等。
     * 前端渲染表单前先调一次，不要在前端硬编码 key 与料号段的对应关系。
     */
    @GetMapping("/form-options")
    public BomResponse<JobFormOptions> formOptions() {
        return BomResponse.ok(JobFormOptions.build());
    }

    /**
     * 创建转换任务。必填：fileUuid、customerCode、options 内的物料状态 / 合并位号 / 所属部门 /
     * 过滤客供料 / 过滤客户专用料标识 / AVL 匹配是否匹配品牌；其余可选。
     */
    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> createJob(@Valid @RequestBody CreateJobRequest request) {
        try {
            String jobUuid = bomJobService.createJob(request.getFileUuid(), request);
            return BomResponse.ok(Map.of("jobUuid", jobUuid));
        } catch (IllegalArgumentException e) {
            // 文件不存在 / 物料状态或部门取值不合法：消息本身面向用户，原样返回便于表单提示
            return BomResponse.error(BomErrorCode.PARAM_INVALID.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("createJob failed", e);
            return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
        }
    }

    @GetMapping
    public BomResponse<Page<JobDetailResponse>> listJobs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return BomResponse.ok(jobQueryService.listJobs(page, pageSize));
    }

    @GetMapping("/{jobUuid}")
    public BomResponse<JobDetailResponse> getJob(@PathVariable String jobUuid) {
        try {
            return BomResponse.ok(jobQueryService.getJob(jobUuid));
        } catch (IllegalArgumentException e) {
            return BomResponse.error(40401, e.getMessage());
        }
    }

    @GetMapping("/{jobUuid}/results")
    public BomResponse<Map<String, Object>> getJobResults(@PathVariable String jobUuid,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int pageSize) {
        try {
            return BomResponse.ok(jobQueryService.getJobResults(jobUuid, page, pageSize));
        } catch (IllegalArgumentException e) {
            return BomResponse.error(40401, e.getMessage());
        } catch (Exception e) {
            log.error("getJobResults failed", e);
            return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
        }
    }

    @PostMapping("/{jobUuid}/cancel")
    public BomResponse<Void> cancelJob(@PathVariable String jobUuid) {
        try {
            jobQueryService.cancelJob(jobUuid);
            return BomResponse.ok();
        } catch (IllegalStateException e) {
            return BomResponse.error(BomErrorCode.STATUS_CONFLICT);
        } catch (IllegalArgumentException e) {
            return BomResponse.error(40401, e.getMessage());
        }
    }

    @PostMapping("/{jobUuid}/retry")
    public BomResponse<Void> retryJob(@PathVariable String jobUuid) {
        try {
            jobQueryService.retryJob(jobUuid);
            return BomResponse.ok();
        } catch (IllegalStateException e) {
            // 带上具体原因（失败步骤不可续跑 / 超过重试上限等），前端直接展示
            return BomResponse.error(BomErrorCode.STATUS_CONFLICT.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return BomResponse.error(40401, e.getMessage());
        }
    }
}
