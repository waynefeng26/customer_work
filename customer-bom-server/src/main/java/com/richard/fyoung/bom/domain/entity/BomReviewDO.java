package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审核提交（bom_review）。 */
@Data
@TableName("bom_review")
public class BomReviewDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long jobId;
    private Long uploadFileId;
    private String reviewerId;
    /** PROCESSING / ACCEPTED / PARTIAL / REJECTED */
    private String status;
    /** JSON */
    private String summary;
    private LocalDateTime createdAt;
}
