package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 审核逐行结论（bom_review_line）。 */
@Data
@TableName("bom_review_line")
public class BomReviewLineDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属审核提交 ID（关联 bom_review.id） */
    private Long reviewId;

    /** 对应的匹配结果行 ID（关联 bom_match_result.id） */
    private Long resultId;

    /** 审核决策：CONFIRM 确认 / PICK_2 改选候选2 / PICK_3 改选候选3 / SPECIFY 人工指定 / REJECT 驳回 / NONE 无结论（见 ReviewDecision） */
    private String decision;

    /** 指定（或改选）的物料编码 */
    private String specifiedCode;

    /** 审核备注 */
    private String comment;

    /** 该行结论是否有效：false 无效 / true 有效 */
    private Boolean valid;

    /** 结论无效的原因 */
    private String invalidReason;
}
