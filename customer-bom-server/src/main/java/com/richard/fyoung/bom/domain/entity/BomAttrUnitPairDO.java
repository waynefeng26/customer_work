package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 数值属性与单位属性配对（bom_attr_unit_pair）。 */
@Data
@TableName("bom_attr_unit_pair")
public class BomAttrUnitPairDO {

    /** 值属性代码，如 capacity / voltage / resistance */
    @TableId(type = IdType.INPUT)
    private String valueAttr;

    /** 对应的单位属性代码，如 unitOfCapacity；值内嵌单位时为 null */
    private String unitAttr;

    /** 量纲类型：CAPACITANCE / RESISTANCE / VOLTAGE / CURRENT / POWER / INDUCTANCE / FREQUENCY / LENGTH / TEMPERATURE / NONE */
    private String quantityKind;

    /** 基准单位：F / Ω / V / A / W / H / Hz / mm / ℃ */
    private String baseUnit;
}
