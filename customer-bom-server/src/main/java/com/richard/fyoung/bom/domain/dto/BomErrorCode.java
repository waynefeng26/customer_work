package com.richard.fyoung.bom.domain.dto;

import lombok.Getter;

/**
 * 接口错误码（业务码前三位对应 HTTP 状态码语义）。
 */
@Getter
public enum BomErrorCode {
    /** 请求参数校验失败 */
    PARAM_INVALID(40001, "参数校验失败"),
    /** 上传文件格式不支持或超出大小限制 */
    FILE_INVALID(40002, "文件格式不支持或超出限制"),
    /** 列映射缺少必需字段，不满足最低要求 */
    MAPPING_INSUFFICIENT(40003, "列映射不满足最低要求"),
    /** 回传的审核文件不属于该任务或结构不符 */
    REVIEW_INVALID(40004, "审核文件不属于该任务或结构不符"),
    /** 未登录或 token 失效 */
    UNAUTHORIZED(40101, "未登录或 token 失效"),
    /** 无权访问该任务（非本人或跨租户） */
    FORBIDDEN(40301, "无权访问该任务"),
    /** 任务当前状态不允许执行该操作 */
    STATUS_CONFLICT(40901, "任务状态不允许该操作"),
    /** 超出并发任务数或 Token 额度 */
    QUOTA_EXCEEDED(42901, "超出并发任务数或 Token 额度"),
    /** 服务内部错误 */
    INTERNAL_ERROR(50001, "内部错误"),
    /** LLM 服务不可用 */
    LLM_UNAVAILABLE(50301, "LLM 服务不可用"),
    /** jeecg-boot 基础数据库（客户/项目）不可达 */
    BASE_DATA_UNAVAILABLE(50302, "客户/项目基础数据库暂不可用");

    /** 业务错误码 */
    private final int code;
    /** 默认错误提示 */
    private final String message;

    BomErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
