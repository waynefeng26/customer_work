package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/** 审核工作簿导出/回收接口（P6 阶段实现）。 */
@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
public class ReviewController {

    @GetMapping("/review-file")
    public BomResponse<Void> downloadReviewFile(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @SaCheckPermission("bom:review")
    @PostMapping("/review")
    public BomResponse<Map<String, Object>> uploadReview(@PathVariable String jobUuid,
                                                         @RequestParam("file") MultipartFile file) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/final-file")
    public BomResponse<Void> downloadFinalFile(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
