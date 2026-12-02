package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 物料四级分类树（bom_material_category，ETL 同步自 PG material_classification）。 */
@Data
@TableName("bom_material_category")
public class BomMaterialCategoryDO {

    /** L4 编码（主键，唯一键） */
    @TableId(type = IdType.INPUT)
    private String level4Code;

    /** L1 大类编码 */
    private String level1Code;

    /** L1 大类名称 */
    private String level1Name;

    /** L2 编码 */
    private String level2Code;

    /** L2 名称 */
    private String level2Name;

    /** L3 编码 */
    private String level3Code;

    /** L3 名称 */
    private String level3Name;

    /** L4 名称 */
    private String level4Name;

    /** L4 英文名 */
    private String level4NameEn;

    /** 简称（如 RES, CAP） */
    private String componentShortName;

    /** 功能描述 */
    private String functionality;

    /** 用途 */
    private String purpose;

    /** 工作原理 */
    private String workingPrinciple;

    /** 标准件/非标准件 */
    private String standardType;

    /** 是否涉及优选 */
    private String preferred;

    /** 同步时间 */
    private LocalDateTime syncedAt;
}
