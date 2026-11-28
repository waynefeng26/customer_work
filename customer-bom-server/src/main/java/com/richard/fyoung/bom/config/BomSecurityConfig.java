package com.richard.fyoung.bom.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * BOM 服务的 Sa-Token 拦截器注册。
 * <p>所有 /api/bom/** 接口要求已登录。BOM 特有权限码（bom:create/bom:review/bom:admin）
 * 通过 @SaCheckPermission 在各 Controller 方法上校验。</p>
 */
@Configuration
public class BomSecurityConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handler -> StpUtil.checkLogin()))
            .addPathPatterns("/api/bom/**")
            .excludePathPatterns(
                "/actuator/**",
                "/swagger-ui/**",
                "/v3/api-docs/**");
    }
}
