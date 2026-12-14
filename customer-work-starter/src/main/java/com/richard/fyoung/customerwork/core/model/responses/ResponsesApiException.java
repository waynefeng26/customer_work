package com.richard.fyoung.customerwork.core.model.responses;

/**
 * Responses 端点返回非 2xx、或流里携带 {@code response.failed} / {@code error} 事件时抛出。
 *
 * <p>消息只包含状态码和<b>截断后的上游错误正文</b>，绝不携带请求头（Authorization）。
 * 这样异常可以安全地进日志、进认证报告的失败摘要。</p>
 */
public class ResponsesApiException extends RuntimeException {

    private final int statusCode;

    public ResponsesApiException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    /** HTTP 状态码；流内错误事件没有状态码时为 0。 */
    public int getStatusCode() {
        return statusCode;
    }
}
