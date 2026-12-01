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

    @TableId(type = IdType.INPUT)
    private String level4Code;

    private Boolean enabled;

    /** JSON 数组：硬约束属性代码，如 ["capacity","voltage","encapsulation"] */
    private String hardAttrs;

    /** JSON 数组：软约束属性代码 */
    private String softAttrs;

    /** JSON 对象：软约束权重，如 {"tolerance":0.3} */
    private String softWeights;

    /** AUTO / MANUAL */
    private String source;

    private String note;
    private String updatedBy;
    private LocalDateTime updatedAt;
}
