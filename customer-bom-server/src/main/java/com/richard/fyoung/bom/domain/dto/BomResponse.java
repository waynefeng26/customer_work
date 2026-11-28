package com.richard.fyoung.bom.domain.dto;

import lombok.Data;

@Data
public class BomResponse<T> {

    private int code;
    private String message;
    private T data;

    public static <T> BomResponse<T> ok(T data) {
        BomResponse<T> r = new BomResponse<>();
        r.setCode(0);
        r.setMessage("ok");
        r.setData(data);
        return r;
    }

    public static <T> BomResponse<T> ok() {
        return ok(null);
    }

    public static <T> BomResponse<T> error(int code, String message) {
        BomResponse<T> r = new BomResponse<>();
        r.setCode(code);
        r.setMessage(message);
        return r;
    }

    public static <T> BomResponse<T> error(BomErrorCode errorCode) {
        return error(errorCode.getCode(), errorCode.getMessage());
    }
}
