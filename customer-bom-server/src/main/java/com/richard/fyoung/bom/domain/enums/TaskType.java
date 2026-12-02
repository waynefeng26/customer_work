package com.richard.fyoung.bom.domain.enums;

/**
 * 任务队列中的任务类型（对应 bom_task.task_type）。EXT_POLL 用于轮询现有 BOM 匹配服务的任务状态。
 */
public enum TaskType {
    /** 状态机步骤任务：执行某个 worker 步骤（如解析、组装） */
    STEP,
    /** LLM 批次任务：按批调用 LLM（计入单任务 LLM 并发限制） */
    LLM_BATCH,
    /** 外部轮询任务：轮询现有 BOM 匹配服务的任务状态 */
    EXT_POLL
}
