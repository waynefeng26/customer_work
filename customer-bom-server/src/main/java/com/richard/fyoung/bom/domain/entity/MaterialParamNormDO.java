package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

/** 物料归一化参数（material_param_norm，联合主键 material_code + attribute_code）。 */
@Data
@TableName("material_param_norm")
public class MaterialParamNormDO {

    /** 物料编码（联合主键之一）。注意：MyBatis-Plus 不直接支持联合主键，这里标记 material_code 为逻辑主键 */
    @TableId(type = IdType.INPUT)
    private String materialCode;

    /** L4 分类编码 */
    private String level4Code;

    /** 逻辑属性代码（联合主键之一，单位已并入数值属性） */
    private String attributeCode;

    /** 文本归一化值（文本型属性、公差等） */
    private String normText;

    /** 数值归一化值（换算到基准单位后） */
    private BigDecimal normNumber;

    /** 参数来源：ATTR 物料属性 / DESC_PARSE 描述解析 / LLM_BACKFILL LLM 回填 */
    private String source;
}
