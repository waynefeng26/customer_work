package com.richard.fyoung.bom.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.richard.fyoung.customerwork.safety.tenant.TenantInterceptors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * BOM 服务的 MyBatis-Plus 插件配置：租户行级过滤 + 分页。
 * <p>复用 starter 的 {@link TenantInterceptors} 构建器，与 admin 保持一致的忽略表口径基础上，
 * 追加 BOM 特有的 L4 配置表。</p>
 */
@Slf4j
@Configuration
public class BomMybatisPlusConfig {

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor(BomTenantProperties tenantProperties) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        if (tenantProperties.isEnabled()) {
            interceptor.addInnerInterceptor(
                TenantInterceptors.build(tenantProperties.getColumnName(), tenantProperties.getIgnoredTables()));
            log.info("bom tenant line filter enabled, column={}, extra-ignored={}",
                tenantProperties.getColumnName(), tenantProperties.getIgnoredTables().size());
        }
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
