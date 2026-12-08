package com.richard.fyoung.bom.config;

import com.richard.fyoung.customerwork.infra.gateway.CrossDbGateway;
import com.richard.fyoung.customerwork.infra.gateway.CrossDbGatewayProvider;
import com.richard.fyoung.customerwork.infra.gateway.CrossDbGateways;
import jakarta.annotation.PreDestroy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.List;

/**
 * jeecg-boot 库（第二数据源）的惰性提供者。
 *
 * <p>首次调用 {@link #get()} / {@link #dataSource()} / {@link #jdbcTemplate()} 才建池并探测连通性，
 * 成功后缓存复用；库不可达时抛 {@code CrossDbUnavailableException}，下次访问原样重试。
 * 启动期绝不连接该库。</p>
 *
 * <p>使用方式：</p>
 * <ul>
 *   <li>直接 SQL：注入本类后 {@code provider.jdbcTemplate().query(...)}；</li>
 *   <li>MyBatis Mapper：把 Mapper 接口 / XML 位置登记到下方 {@link #MAPPER_CLASSES} /
 *       {@link #MAPPER_XML_LOCATIONS}，再用 {@code provider.get().getMapper(XxxMapper.class)}。
 *       这类 Mapper <b>不能</b>放进主库的 Mapper 扫描范围，否则会被绑到主数据源。</li>
 * </ul>
 */
@Component
public class BomJeecgDataSourceProvider {

    /** 无 XML、只用 BaseMapper CRUD 的 Mapper 接口（暂无）。 */
    static final List<Class<?>> MAPPER_CLASSES = List.of();

    /** Mapper XML 的 classpath 模式（暂无）。 */
    static final List<String> MAPPER_XML_LOCATIONS = List.of();

    private final CrossDbGatewayProvider<CrossDbGateway> provider;
    private volatile JdbcTemplate jdbcTemplate;

    public BomJeecgDataSourceProvider(BomJeecgDataSourceProperties properties) {
        this.provider = CrossDbGateways.lazy(properties::toSettings,
            MAPPER_CLASSES, MAPPER_XML_LOCATIONS, gateway -> gateway);
    }

    /** 取跨库环境（惰性建连 + 探测 + 缓存）。 */
    public CrossDbGateway get() {
        return provider.get();
    }

    public DataSource dataSource() {
        return get().dataSource();
    }

    /** 基于第二数据源的 JdbcTemplate（惰性创建并缓存）。 */
    public JdbcTemplate jdbcTemplate() {
        JdbcTemplate current = jdbcTemplate;
        if (current == null) {
            synchronized (this) {
                current = jdbcTemplate;
                if (current == null) {
                    current = new JdbcTemplate(dataSource());
                    jdbcTemplate = current;
                }
            }
        }
        return current;
    }

    @PreDestroy
    public void close() {
        provider.close();
    }
}
