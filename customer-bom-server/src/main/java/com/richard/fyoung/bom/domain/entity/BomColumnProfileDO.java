package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 客户列映射模板（bom_column_profile）。 */
@Data
@TableName("bom_column_profile")
public class BomColumnProfileDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 客户编码 */
    private String customerCode;

    /** 模板名称 */
    private String profileName;

    /** 表头签名（列头内容的 SHA-1，用于模板去重与命中） */
    private String headerSignature;

    /** 表头行偏移（表头所在行号） */
    private Integer headerRowOffset;

    /** 列映射关系（JSON：标准模板字段 → 客户列名） */
    private String mapping;

    /** 是否自动确认：false 需用户确认 / true 命中后自动确认 */
    private Boolean autoConfirm;

    /** 模板来源：AGENT 由 Agent 沉淀 / IMPORTED_FROM_BM 从现有匹配服务导入 */
    private String source;

    /** 创建人工号 */
    private String createdBy;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
