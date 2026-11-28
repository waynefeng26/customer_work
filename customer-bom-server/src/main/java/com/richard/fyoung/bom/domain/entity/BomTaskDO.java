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

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long jobId;
    /** STEP / LLM_BATCH / EXT_POLL */
    private String taskType;
    private String step;
    private Integer batchNo;
    /** JSON */
    private String payload;
    private String status;
    private Integer priority;
    private Integer attempts;
    private LocalDateTime runAfter;
    private String lockedBy;
    private LocalDateTime lockedAt;
    private String lastError;
    private LocalDateTime createdAt;
}
