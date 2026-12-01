package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/** 审核工作簿导出/回收接口。 */
@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;

    @GetMapping("/review-file")
    public ResponseEntity<byte[]> downloadReviewFile(@PathVariable String jobUuid) {
        byte[] excel = reviewService.exportReviewFile(jobUuid);
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=review_" + jobUuid + ".xlsx")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(excel);
    }

    @SaCheckPermission("bom:review")
    @PostMapping("/review")
    public BomResponse<Map<String, Object>> uploadReview(@PathVariable String jobUuid,
                                                         @RequestParam("file") MultipartFile file) {
        String reviewerId = StpUtil.getLoginIdAsString();
        Map<String, Object> result = reviewService.uploadReview(jobUuid, file, reviewerId);
        boolean success = Boolean.TRUE.equals(result.get("success"));
        if (success) {
            return BomResponse.ok(result);
        } else {
            return BomResponse.error(40001, String.valueOf(result.getOrDefault("reason", "审核失败")));
        }
    }

    @GetMapping("/final-file")
    public ResponseEntity<byte[]> downloadFinalFile(@PathVariable String jobUuid) {
        byte[] excel = reviewService.downloadFinalFile(jobUuid);
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=final_" + jobUuid + ".xlsx")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(excel);
    }
}
