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

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 任务唯一标识（UUID，对外使用） */
    private String jobUuid;

    /** 租户标识 */
    private String tenantId;

    /** 任务发起人工号 */
    private String ownerId;

    /** 任务发起人所属部门 */
    private String ownerDept;

    /** 智能体工作台会话 ID（从 MCP 对话上下文传入） */
    private String sessionId;

    /** 客户编码 */
    private String customerCode;

    /** 项目号 */
    private String projectNo;

    /** BOM 类型：OEM / ODM */
    private String bomType;

    /** 源文件 ID（关联 bom_file.id） */
    private Long sourceFileId;

    /** 源文件中用于转换的 Sheet 名称 */
    private String sheetName;

    /** 表头所在行号 */
    private Integer headerRow;

    /** 数据起始行号 */
    private Integer dataStartRow;

    /** 用户确认后的列映射（JSON） */
    private String columnMapping;

    /** 采用的列映射模板 ID（关联 bom_column_profile.id） */
    private Long profileId;

    /** 转换参数（JSON） */
    private String options;

    /** 任务状态（见 JobStatus） */
    private String status;

    /** 执行进度（JSON：当前步骤/批次/命中数） */
    private String progress;

    /** 统计信息（JSON：各级命中数/风险等级分布） */
    private String stats;

    /** 现有 BOM 匹配服务的任务 ID */
    private String extJobId;

    /** 现有 BOM 匹配服务的任务状态 */
    private String extStatus;

    /** 现有 BOM 匹配服务结果是否已同步：false 否 / true 是 */
    private Boolean extResultSynced;

    /** LLM 各节点使用的提示词版本与模型（JSON） */
    private String promptVersions;

    /** 失败原因 */
    private String errorMessage;

    /** 失败所处步骤（PARSING / MATCHING_DET / MATCHING_PARAM / ASSEMBLING），续跑时据此恢复入口状态 */
    private String failedStep;

    /** 失败类型：RETRYABLE / NEEDS_FIX / FATAL（见 ErrorKind） */
    private String errorKind;

    /** 失败后已续跑次数 */
    private Integer retryCount;

    /** 审核工作簿文件 ID（关联 bom_file.id） */
    private Long reviewFileId;

    /** 最终 BOM 文件 ID（关联 bom_file.id） */
    private Long finalFileId;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
