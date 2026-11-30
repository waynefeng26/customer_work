package com.richard.fyoung.bom.client;

import lombok.Getter;

/**
 * 调用现有 BOM 匹配服务时的异常。
 */
@Getter
public class BomServiceException extends RuntimeException {

    private final int httpStatus;
    private final String responseBody;

    public BomServiceException(String message, int httpStatus, String responseBody) {
        super(message);
        this.httpStatus = httpStatus;
        this.responseBody = responseBody;
    }

    public BomServiceException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = 0;
        this.responseBody = null;
    }
}
