package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 属性取值别名（bom_value_alias）。 */
@Data
@TableName("bom_value_alias")
public class BomValueAliasDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 属性代码，"*" 表示通用 */
    private String attributeCode;

    /** L4 编码，null 表示所有 L4 通用 */
    private String level4Code;

    /** 别名值，如 "±10%"、"805" */
    private String alias;

    /** 规范值，如 "K"、"0805" */
    private String canonical;
}
