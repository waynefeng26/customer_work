package com.richard.fyoung.bom;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class BomAgentApplicationTest {

    @Test
    void contextLoads() {
        // 验证 Spring 上下文能正常加载
    }
}
