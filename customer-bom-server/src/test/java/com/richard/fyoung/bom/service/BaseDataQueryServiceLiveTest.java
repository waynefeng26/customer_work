package com.richard.fyoung.bom.service;

import com.richard.fyoung.bom.config.BomJeecgDataSourceProperties;
import com.richard.fyoung.bom.config.BomJeecgDataSourceProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 连真实 jeecg-boot 库的冒烟测试。默认跳过；设置环境变量
 * {@code BOM_JEECG_LIVE_TEST=true} 并提供 {@code BOM_JEECG_DB_URL/USER/PASSWORD} 后才会运行。
 */
@EnabledIfEnvironmentVariable(named = "BOM_JEECG_LIVE_TEST", matches = "true")
class BaseDataQueryServiceLiveTest {

    @Test
    void queryRealTables() {
        BomJeecgDataSourceProperties p = new BomJeecgDataSourceProperties();
        p.setUrl(System.getenv("BOM_JEECG_DB_URL"));
        p.setUsername(System.getenv("BOM_JEECG_DB_USER"));
        p.setPassword(System.getenv("BOM_JEECG_DB_PASSWORD"));
        p.setReadOnly(true);
        BomJeecgDataSourceProvider provider = new BomJeecgDataSourceProvider(p);
        try {
            BaseDataQueryService service = new BaseDataQueryService(provider);

            var customers = service.pageCustomers(null, null, 1, 5);
            assertThat(customers.total()).isPositive();
            assertThat(customers.records()).hasSize(5);
            var first = customers.records().get(0);
            assertThat(service.getCustomer(first.customerCode())).isPresent();
            assertThat(service.pageCustomers(first.customerName(), null, 1, 5).total()).isPositive();

            var projects = service.pageProjects(null, null, null, 1, 5);
            assertThat(projects.total()).isPositive();
            assertThat(projects.records()).hasSize(5);
            assertThat(service.listProjectsByNo(projects.records().get(0).projectNo())).isNotEmpty();
        } finally {
            provider.close();
        }
    }
}
