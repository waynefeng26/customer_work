package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 任务队列（bom_task）。 */
@Data
@TableName("bom_task")
public class BomTaskDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属转换任务 ID（关联 bom_job.id） */
    private Long jobId;

    /** 队列任务类型：STEP 状态机步骤 / LLM_BATCH LLM 批次 / EXT_POLL 外部服务轮询（见 TaskType） */
    private String taskType;

    /** 对应的状态机步骤（见 JobStatus） */
    private String step;

    /** 批次号（LLM_BATCH 任务使用） */
    private Integer batchNo;

    /** 任务载荷（JSON） */
    private String payload;

    /** 队列任务状态：QUEUED 排队中 / RUNNING 执行中 / DONE 已完成 / FAILED 已失败（见 TaskStatus） */
    private String status;

    /** 优先级，数值越小越先执行 */
    private Integer priority;

    /** 已尝试执行次数 */
    private Integer attempts;

    /** 最早可执行时间（用于延迟重试） */
    private LocalDateTime runAfter;

    /** 领取该任务的 worker 标识 */
    private String lockedBy;

    /** 领取（加锁）时间，超时未完成会被回收 */
    private LocalDateTime lockedAt;

    /** 最近一次执行失败的错误信息 */
    private String lastError;

    /** 创建时间 */
    private LocalDateTime createdAt;
}
