package com.richard.fyoung.bom.config;

import com.richard.fyoung.customerwork.infra.gateway.CrossDbConnectionSettings;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * BOM 服务的第二数据源：jeecg-boot 库（{@code bom.datasource.jeecg.*}）。
 *
 * <p>主数据源仍是 {@code spring.datasource}（BOM 自有库，承载 Flyway / MyBatis-Plus 全局 Mapper / 租户过滤）。
 * 本数据源按项目既有的跨库门面约定（starter 的 {@code CrossDbGateways}）旁路接入：
 * 独立连接池、<b>惰性建连</b>（启动期不触碰该库）、不进 Spring 容器的 DataSource 候选，
 * 因此不会影响主库的自动装配。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom.datasource.jeecg")
public class BomJeecgDataSourceProperties {

    /** 连接池名（日志/异常定位用） */
    private String poolName = "bom-jeecg-pool";

    /** JDBC URL；留空表示未配置，首次访问时报错而不是启动失败 */
    private String url;

    private String username;

    private String password;

    private String driverClassName = CrossDbConnectionSettings.DEFAULT_DRIVER_CLASS;

    /** 池上限：旁路访问，不宜开大 */
    private int maximumPoolSize = CrossDbConnectionSettings.DEFAULT_MAX_POOL_SIZE;

    /** 最小空闲连接，0 表示闲时不占连接 */
    private int minimumIdle = 0;

    /** 取连接超时（毫秒），库不可达时快速失败 */
    private long connectionTimeoutMs = 5000L;

    /** 是否只读：打开后 Hikari 把连接置为只读，误写立即报错 */
    private boolean readOnly = false;

    /** 转成 starter 跨库门面所需的连接参数。 */
    public CrossDbConnectionSettings toSettings() {
        return CrossDbConnectionSettings.builder(poolName, url)
            .credentials(username, password)
            .driverClassName(driverClassName)
            .maximumPoolSize(maximumPoolSize)
            .minimumIdle(minimumIdle)
            .connectionTimeoutMs(connectionTimeoutMs)
            .readOnly(readOnly)
            .build();
    }
}
