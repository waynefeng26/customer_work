package com.richard.fyoung.bom.tenant;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 从请求里解析当前租户。抽成接口是为了让拦截器的生命周期（设置/清理/异步泄漏）
 * 能脱离 Sa-Token 与 Redis 单独测试。
 */
@FunctionalInterface
public interface BomTenantResolver {

    /** @return 当前请求的租户；无法确定时返回 {@code null} */
    String resolve(HttpServletRequest request);
}
