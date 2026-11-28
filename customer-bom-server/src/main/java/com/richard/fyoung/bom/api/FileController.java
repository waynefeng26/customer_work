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

/** 文件上传元数据管理（文件解析由现有 BOM 服务完成，P1 阶段实现）。 */
@RestController
@RequestMapping("/api/bom/files")
public class FileController {

    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> uploadFile(@RequestParam("file") MultipartFile file) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/{fileUuid}")
    public BomResponse<Void> downloadFile(@PathVariable String fileUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
