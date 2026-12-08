package com.richard.fyoung.bom.config;

import com.richard.fyoung.customerwork.infra.gateway.CrossDbUnavailableException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BomJeecgDataSourceProviderTest {

    @Test
    void settingsMapFromProperties() {
        BomJeecgDataSourceProperties p = new BomJeecgDataSourceProperties();
        p.setUrl("jdbc:mysql://10.16.9.91:3306/jeecg-boot");
        p.setUsername("u");
        p.setPassword("p");
        p.setMaximumPoolSize(5);

        var s = p.toSettings();

        assertThat(s.poolName()).isEqualTo("bom-jeecg-pool");
        assertThat(s.jdbcUrl()).isEqualTo("jdbc:mysql://10.16.9.91:3306/jeecg-boot");
        assertThat(s.username()).isEqualTo("u");
        assertThat(s.maximumPoolSize()).isEqualTo(5);
    }

    @Test
    void constructionIsLazyAndUnreachableDbFailsOnFirstUse() {
        BomJeecgDataSourceProperties p = new BomJeecgDataSourceProperties();
        // 本机不可达端口：构造期不得连库；首次使用才失败，且是明确的"库不可达"异常
        p.setUrl("jdbc:mysql://127.0.0.1:1/none?connectTimeout=500");
        p.setUsername("u");
        p.setPassword("p");
        p.setConnectionTimeoutMs(1000);

        BomJeecgDataSourceProvider provider = new BomJeecgDataSourceProvider(p);

        assertThatThrownBy(provider::get).isInstanceOf(CrossDbUnavailableException.class);
        provider.close();
    }
}
