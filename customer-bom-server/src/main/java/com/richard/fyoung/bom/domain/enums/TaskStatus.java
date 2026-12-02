package com.richard.fyoung.bom.domain.enums;

/**
 * 任务队列中的任务状态（对应 bom_task.status）。
 */
public enum TaskStatus {
    /** 排队中，等待 worker 领取 */
    QUEUED,
    /** 执行中，已被 worker 加锁 */
    RUNNING,
    /** 已完成 */
    DONE,
    /** 已失败（重试次数耗尽） */
    FAILED
}
