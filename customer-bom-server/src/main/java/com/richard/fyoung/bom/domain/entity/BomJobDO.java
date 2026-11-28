package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** Agent 转换任务（bom_job）。 */
@Data
@TableName("bom_job")
public class BomJobDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String jobUuid;
    private String tenantId;
    private String ownerId;
    private String ownerDept;
    private String customerCode;
    private String projectNo;
    private String bomType;
    private Long sourceFileId;
    private String sheetName;
    private Integer headerRow;
    private Integer dataStartRow;
    /** JSON: 确认后的列映射 */
    private String columnMapping;
    private Long profileId;
    /** JSON: 转换参数 */
    private String options;
    private String status;
    /** JSON: 当前步骤/批次/命中数 */
    private String progress;
    /** JSON: 各级命中/风险分布 */
    private String stats;
    /** 现有 BOM 匹配服务的 jobId */
    private String extJobId;
    /** 现有服务的任务状态 */
    private String extStatus;
    /** 现有服务结果是否已同步 */
    private Boolean extResultSynced;
    /** JSON: LLM 节点版本与模型 */
    private String promptVersions;
    private String errorMessage;
    private Long reviewFileId;
    private Long finalFileId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
