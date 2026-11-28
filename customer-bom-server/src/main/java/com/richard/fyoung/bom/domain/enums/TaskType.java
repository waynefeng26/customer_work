package com.richard.fyoung.bom.domain.enums;

/**
 * 任务队列中的任务类型。EXT_POLL 用于轮询现有 BOM 匹配服务的任务状态。
 */
public enum TaskType {
    STEP, LLM_BATCH, EXT_POLL
}
