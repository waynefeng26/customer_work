package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 上传文件元数据（bom_file）。 */
@Data
@TableName("bom_file")
public class BomFileDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private String fileUuid;
    private String purpose;
    private String originalName;
    private String storagePath;
    private Long sizeBytes;
    private String sha256;
    private String uploadedBy;
    private LocalDateTime createdAt;
}
