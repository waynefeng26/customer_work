package com.richard.fyoung.bom.domain.enums;

/**
 * 任务失败类型（对应 bom_job.error_kind）。决定失败后智能体/用户该怎么处理。
 */
public enum ErrorKind {
    /** 网络、授权、超时、下游 5xx 等：问题排除后可直接从失败步骤续跑 */
    RETRYABLE,
    /** 数据或配置问题（如下游校验 Excel 格式不通过）：修复后仍可续跑 */
    NEEDS_FIX,
    /** 不可续跑（数据缺失、任务本身异常）：需新建任务 */
    FATAL;

    public static ErrorKind ofOrDefault(String name) {
        if (name == null) {
            return RETRYABLE;
        }
        try {
            return valueOf(name);
        } catch (IllegalArgumentException e) {
            return RETRYABLE;
        }
    }
}
