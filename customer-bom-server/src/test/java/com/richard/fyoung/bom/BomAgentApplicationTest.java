package com.richard.fyoung.bom;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上下文装配测试。使用 test profile（H2 + starter 记忆域降为 memory），因此不需要本机 MySQL。
 */
@SpringBootTest
@ActiveProfiles("test")
class BomAgentApplicationTest {

    @Autowired
    ApplicationContext ctx;

    @Test
    void contextLoads() {
        // 上下文能正常加载（Sa-Token 拦截器、Controller、MyBatis-Plus、Properties 装配无冲突）
    }

    @Test
    void keyBeans_areWired() {
        assertNotNull(ctx.getBean(MybatisPlusInterceptor.class), "租户 + 分页插件链");
        assertNotNull(ctx.getBean(BomServiceClient.class));
        assertNotNull(ctx.getBean("bomServiceRestTemplate", RestTemplate.class));
        // 11 个 Agent 自有表对应的 Mapper 都被扫描注册
        assertNotNull(ctx.getBean(BomJobMapper.class));
        assertEquals(11, ctx.getBeanNamesForType(com.baomidou.mybatisplus.core.mapper.BaseMapper.class).length);
    }

    @Test
    void tenantWiring_isActiveByDefault() {
        // bom.tenant.enabled 默认 true：SQL 租户拦截器已装配，则请求入口写租户 + Reactor 传播也必须装配，
        // 否则每个请求都会缺租户上下文而 fail-closed
        assertNotNull(ctx.getBean(com.richard.fyoung.bom.config.BomTenantWebConfig.class));
        assertNotNull(ctx.getBean(com.richard.fyoung.bom.tenant.BomTenantResolver.class));
        assertNotNull(ctx.getBean(com.richard.fyoung.bom.api.SseDemoController.class));
    }

    @Test
    void bomProperties_boundFromApplicationYml() {
        BomProperties p = ctx.getBean(BomProperties.class);
        assertEquals(60, p.getServiceTimeoutSeconds());
        assertEquals("20", p.getDeptPrefixes().get("2"));
        assertTrue(p.getKeyMaterialRanks().contains("CCRTL"));
    }
}
