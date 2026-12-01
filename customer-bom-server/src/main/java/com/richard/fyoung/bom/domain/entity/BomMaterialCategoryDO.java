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

    @TableId(type = IdType.INPUT)
    private String level4Code;

    private String level1Code;
    private String level1Name;
    private String level2Code;
    private String level2Name;
    private String level3Code;
    private String level3Name;
    private String level4Name;
    private String level4NameEn;
    private String componentShortName;
    private String functionality;
    private String purpose;
    private String workingPrinciple;
    private String standardType;
    private String preferred;
    private LocalDateTime syncedAt;
}
