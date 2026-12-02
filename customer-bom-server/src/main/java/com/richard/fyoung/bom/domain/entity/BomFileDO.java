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

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 文件唯一标识（UUID，对外使用） */
    private String fileUuid;

    /** 文件用途：SOURCE 原始BOM / REVIEW_EXPORT 审核工作簿导出 / REVIEW_UPLOAD 审核工作簿回传 / FINAL_EXPORT 最终BOM导出（见 FilePurpose） */
    private String purpose;

    /** 原始文件名 */
    private String originalName;

    /** 对象存储路径 */
    private String storagePath;

    /** 文件大小（字节） */
    private Long sizeBytes;

    /** 文件内容 SHA-256 摘要（64 位十六进制） */
    private String sha256;

    /** 上传人工号 */
    private String uploadedBy;

    /** 创建时间 */
    private LocalDateTime createdAt;
}
