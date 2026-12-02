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

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属转换任务 ID（关联 bom_job.id） */
    private Long jobId;

    /** 回传的审核工作簿文件 ID（关联 bom_file.id） */
    private Long uploadFileId;

    /** 审核人工号 */
    private String reviewerId;

    /** 审核状态：PROCESSING 处理中 / ACCEPTED 全部通过 / PARTIAL 部分通过 / REJECTED 被拒绝 */
    private String status;

    /** 审核汇总信息（JSON） */
    private String summary;

    /** 创建时间 */
    private LocalDateTime createdAt;
}
