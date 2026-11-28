package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 审核逐行结论（bom_review_line）。 */
@Data
@TableName("bom_review_line")
public class BomReviewLineDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long reviewId;
    private Long resultId;
    /** CONFIRM / PICK_2 / PICK_3 / SPECIFY / REJECT / NONE */
    private String decision;
    private String specifiedCode;
    private String comment;
    private Boolean valid;
    private String invalidReason;
}
