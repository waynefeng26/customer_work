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

    /** 物料编码（主键） */
    @TableId(type = IdType.INPUT)
    private String materialCode;

    /** 物料名称 */
    private String materialName;

    /** 物料状态：AP / CA / NA / YF / ... */
    private String status;

    /** L4 分类编码 */
    private String level4Code;

    /** 制造商代码 */
    private String manufacturerCode;

    /** 制造商名称 */
    private String manufacturerName;

    /** 镜像刷新时间 */
    private LocalDateTime refreshedAt;
}
