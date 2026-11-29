package com.richard.fyoung.bom.tenant;

import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 把登录态里的租户写入 {@link TenantContext}，供持久层租户拦截器读取。
 *
 * <p><b>异步请求的泄漏陷阱</b>：Controller 返回 {@code Flux}（SSE）时 MVC 进入异步，
 * 原请求线程会<b>不经过 {@code afterCompletion}</b> 直接还回线程池，只触发
 * {@link #afterConcurrentHandlingStarted}。如果只在 {@code afterCompletion} 清理，
 * 这条线程上的租户会一直留着，被后面完全不相干的请求读到——串租户比查不到数据危险得多。
 * 所以两个回调都必须清。异步分发回来时 MVC 会在新线程上重新执行 {@code preHandle}，
 * 租户随之重新写入。</p>
 *
 * <p>{@code /api/bom/**} 全部要求登录（Sa-Token 拦截器先跑），因此到这里租户为空说明会话残缺，
 * 一律 401，不放行。</p>
 */
public class BomTenantContextInterceptor implements AsyncHandlerInterceptor {

    private final BomTenantResolver resolver;

    public BomTenantContextInterceptor(BomTenantResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
        throws IOException {
        String tenantId = resolver.resolve(request);
        if (tenantId == null || !TenantContext.isValidTenantId(tenantId)) {
            TenantContext.clear();
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"code\":" + BomErrorCode.UNAUTHORIZED.getCode()
                + ",\"message\":\"" + BomErrorCode.UNAUTHORIZED.getMessage() + "\",\"data\":null}");
            return false;
        }
        TenantContext.set(tenantId);
        return true;
    }

    @Override
    public void afterConcurrentHandlingStarted(HttpServletRequest request, HttpServletResponse response,
                                               Object handler) {
        TenantContext.clear();
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        TenantContext.clear();
    }
}
