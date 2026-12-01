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
        // Agent 自有表对应的 Mapper 都被扫描注册（P5+Jev 阶段新增了多个 Mapper）
        assertNotNull(ctx.getBean(BomJobMapper.class));
        assertEquals(19, ctx.getBeanNamesForType(com.baomidou.mybatisplus.core.mapper.BaseMapper.class).length);
    }

    @Test
    void tenantWiring_configConsistency() {
        // test profile 显式设 bom.tenant.enabled=false (H2 不支持 CAST AS BINARY 租户过滤)，
        // 此时 BomTenantWebConfig 不装配是正确的。验证 Controller 和 Properties 存在即可。
        assertNotNull(ctx.getBean(com.richard.fyoung.bom.config.BomTenantProperties.class));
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
