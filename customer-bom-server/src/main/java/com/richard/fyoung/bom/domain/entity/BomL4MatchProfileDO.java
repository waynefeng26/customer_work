package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** L4 参数匹配策略（bom_l4_match_profile，全局共享，不参与租户过滤）。 */
@Data
@TableName("bom_l4_match_profile")
public class BomL4MatchProfileDO {

    /** L4 分类编码（主键） */
    @TableId(type = IdType.INPUT)
    private String level4Code;

    /** 是否启用该策略：false 停用 / true 启用 */
    private Boolean enabled;

    /** 硬约束属性代码数组（JSON），如 ["capacity","voltage","encapsulation"] */
    private String hardAttrs;

    /** 软约束属性代码数组（JSON） */
    private String softAttrs;

    /** 软约束权重映射（JSON 对象），如 {"tolerance":0.3} */
    private String softWeights;

    /** 策略来源：AUTO 自动生成 / MANUAL 人工维护 */
    private String source;

    /** 备注 */
    private String note;

    /** 最后更新人 */
    private String updatedBy;

    /** 最后更新时间 */
    private LocalDateTime updatedAt;
}
