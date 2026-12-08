package com.richard.fyoung.bom.api;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.customerwork.infra.gateway.CrossDbUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice(basePackages = "com.richard.fyoung.bom.api")
public class GlobalExceptionHandler {

    @ExceptionHandler(NotLoginException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public BomResponse<Void> handleNotLogin(NotLoginException e) {
        return BomResponse.error(BomErrorCode.UNAUTHORIZED);
    }

    @ExceptionHandler(NotPermissionException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public BomResponse<Void> handleNotPermission(NotPermissionException e) {
        return BomResponse.error(BomErrorCode.FORBIDDEN);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public BomResponse<Void> handleValidation(BindException e) {
        // 带上字段级提示（如"请选择客户编号"），前端可直接展示；校验注解的 message 都是面向用户的文案
        String detail = e.getBindingResult().getFieldErrors().stream()
            .map(fe -> fe.getDefaultMessage() != null ? fe.getDefaultMessage() : fe.getField())
            .distinct()
            .collect(Collectors.joining("；"));
        return detail.isEmpty()
            ? BomResponse.error(BomErrorCode.PARAM_INVALID)
            : BomResponse.error(BomErrorCode.PARAM_INVALID.getCode(), detail);
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public BomResponse<Void> handleUnreadable(Exception e) {
        // 请求体不是合法 JSON 或字段类型不对（如把"是/否"字段传成了字符串）
        return BomResponse.error(BomErrorCode.PARAM_INVALID);
    }

    @ExceptionHandler(CrossDbUnavailableException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public BomResponse<Void> handleBaseDataUnavailable(CrossDbUnavailableException e) {
        // 详细原因（含 JDBC URL）只进日志，不回给前端
        log.error("base data datasource unavailable: {}", e.rootMessage());
        return BomResponse.error(BomErrorCode.BASE_DATA_UNAVAILABLE);
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public BomResponse<Void> handleGeneral(Exception e) {
        log.error("unexpected error", e);
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}
