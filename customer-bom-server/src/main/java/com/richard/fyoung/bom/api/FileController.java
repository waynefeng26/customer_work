package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.service.BomJobService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/** 文件上传元数据管理。 */
@Slf4j
@RestController
@RequestMapping("/api/bom/files")
@RequiredArgsConstructor
public class FileController {

    private final BomJobService bomJobService;

    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> uploadFile(@RequestParam("file") MultipartFile file) {
        try {
            String fileUuid = bomJobService.uploadFile(file);
            return BomResponse.ok(Map.of("fileUuid", fileUuid));
        } catch (IllegalArgumentException e) {
            return BomResponse.error(BomErrorCode.FILE_INVALID);
        } catch (Exception e) {
            log.error("uploadFile failed", e);
            return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
        }
    }

    @GetMapping("/{fileUuid}")
    public BomResponse<Void> downloadFile(@PathVariable String fileUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
