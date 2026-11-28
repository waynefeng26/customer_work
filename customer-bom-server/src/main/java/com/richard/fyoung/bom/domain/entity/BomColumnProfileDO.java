package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 客户列映射模板（bom_column_profile）。 */
@Data
@TableName("bom_column_profile")
public class BomColumnProfileDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private String customerCode;
    private String profileName;
    private String headerSignature;
    private Integer headerRowOffset;
    /** JSON */
    private String mapping;
    private Boolean autoConfirm;
    /** AGENT / IMPORTED_FROM_BM */
    private String source;
    private String createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
