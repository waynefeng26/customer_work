package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 位号前缀/关键词到 L4 候选映射（bom_l4_hint）。 */
@Data
@TableName("bom_l4_hint")
public class BomL4HintDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** PREFIX / KEYWORD */
    private String hintType;

    /** 前缀如 "R"；关键词为正则如 "(?i)\\bMLCC\\b|陶瓷电容" */
    private String pattern;

    /** JSON 数组：L4 编码列表，如 ["11060201","11060203"] */
    private String level4Codes;

    private Integer priority;
}
