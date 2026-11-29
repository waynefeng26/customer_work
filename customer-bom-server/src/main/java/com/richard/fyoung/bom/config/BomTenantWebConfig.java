package com.richard.fyoung.bom.config;

import com.richard.fyoung.bom.tenant.BomTenantContextInterceptor;
import com.richard.fyoung.bom.tenant.BomTenantContextPropagation;
import com.richard.fyoung.bom.tenant.BomTenantResolver;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 租户上下文装配：请求入口写入 {@code TenantContext} + Reactor 跨线程传播。
 *
 * <p>开关与 {@link BomTenantProperties#isEnabled()} 同源，缺省 {@code matchIfMissing=true}
 * 与其 Java 默认值（true）一致——若这里缺省不装、而持久层按默认值装了 SQL 租户拦截器，
 * 每个请求都会缺租户上下文而 fail-closed。</p>
 *
 * <p>租户拦截器排在 Sa-Token 登录拦截器之后：未登录请求先被拦下。</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "bom.tenant", name = "enabled", havingValue = "true", matchIfMissing = true)
public class BomTenantWebConfig implements WebMvcConfigurer {

    private final BomTenantResolver resolver;

    public BomTenantWebConfig(BomTenantResolver resolver) {
        this.resolver = resolver;
    }

    @PostConstruct
    public void installContextPropagation() {
        BomTenantContextPropagation.install();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new BomTenantContextInterceptor(resolver))
            .addPathPatterns("/api/bom/**")
            .excludePathPatterns("/actuator/**", "/swagger-ui/**", "/v3/api-docs/**")
            .order(Ordered.LOWEST_PRECEDENCE);
    }
}
