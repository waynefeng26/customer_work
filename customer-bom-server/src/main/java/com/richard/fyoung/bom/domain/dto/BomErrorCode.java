package com.richard.fyoung.bom.domain.dto;

import lombok.Getter;

@Getter
public enum BomErrorCode {
    PARAM_INVALID(40001, "参数校验失败"),
    FILE_INVALID(40002, "文件格式不支持或超出限制"),
    MAPPING_INSUFFICIENT(40003, "列映射不满足最低要求"),
    REVIEW_INVALID(40004, "审核文件不属于该任务或结构不符"),
    UNAUTHORIZED(40101, "未登录或 token 失效"),
    FORBIDDEN(40301, "无权访问该任务"),
    STATUS_CONFLICT(40901, "任务状态不允许该操作"),
    QUOTA_EXCEEDED(42901, "超出并发任务数或 Token 额度"),
    INTERNAL_ERROR(50001, "内部错误"),
    LLM_UNAVAILABLE(50301, "LLM 服务不可用");

    private final int code;
    private final String message;

    BomErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
