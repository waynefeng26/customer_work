package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 制造商名称别名映射（bom_mfr_alias）。 */
@Data
@TableName("bom_mfr_alias")
public class BomMfrAliasDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 别名（大写存储） */
    private String aliasName;

    /** 标准名称 */
    private String canonicalName;
}
