package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.domain.dto.JobDetailResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 转换任务接口（编排器骨架，P1 阶段实现）。 */
@RestController
@RequestMapping("/api/bom/jobs")
public class JobController {

    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> createJob(@Valid @RequestBody CreateJobRequest request) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping
    public BomResponse<List<JobDetailResponse>> listJobs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/{jobUuid}")
    public BomResponse<JobDetailResponse> getJob(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @PostMapping("/{jobUuid}/cancel")
    public BomResponse<Void> cancelJob(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @PostMapping("/{jobUuid}/retry")
    public BomResponse<Void> retryJob(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
