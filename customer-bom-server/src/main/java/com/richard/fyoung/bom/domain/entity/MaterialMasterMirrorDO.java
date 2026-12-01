package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 物料主数据镜像（material_master_mirror，候选查询筛选用）。 */
@Data
@TableName("material_master_mirror")
public class MaterialMasterMirrorDO {

    @TableId(type = IdType.INPUT)
    private String materialCode;

    private String materialName;
    /** AP / CA / NA / YF / ... */
    private String status;
    private String level4Code;
    private String manufacturerCode;
    private String manufacturerName;
    private LocalDateTime refreshedAt;
}
