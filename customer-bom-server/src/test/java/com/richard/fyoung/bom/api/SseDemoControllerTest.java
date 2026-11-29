package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.tenant.BomTenantContextInterceptor;
import com.richard.fyoung.bom.tenant.BomTenantContextPropagation;
import com.richard.fyoung.bom.tenant.BomTenantResolver;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SSE 示例接口 + 租户拦截器的端到端（MVC 层）测试。
 * 租户来源用请求头 {@code X-Test-Tenant} 模拟登录会话，这样不依赖 Sa-Token / Redis。
 * MockMvc 在调用线程上执行，所以"perform 返回后调用线程的 ThreadLocal 是否干净"可以被确定性地断言。
 */
class SseDemoControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        BomTenantContextPropagation.install();
        TenantContext.clear();
        BomTenantResolver resolver = req -> req.getHeader("X-Test-Tenant");
        mvc = MockMvcBuilders.standaloneSetup(new SseDemoController())
            .addInterceptors(new BomTenantContextInterceptor(resolver))
            .build();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void stream_emitsEveryEventWithTheCallersTenant_onAnotherThread() throws Exception {
        MvcResult started = mvc.perform(get("/api/bom/demo/stream?count=4").header("X-Test-Tenant", "tenant-a"))
            .andExpect(request().asyncStarted())
            .andReturn();

        String body = completeAndReadBody(started);

        long messages = Arrays.stream(body.split("\n")).filter(l -> l.equals("data:tenant=tenant-a")).count();
        assertEquals(4, messages, "4 个事件都应读到 tenant-a，实际响应体:\n" + body);
        assertFalse(body.contains("tenant=null"), "不应出现丢租户的事件:\n" + body);
        assertTrue(body.contains("event:done"), "应以 done 事件结束:\n" + body);
        assertTrue(body.contains("data:[DONE]"));
    }

    @Test
    void differentRequests_seeTheirOwnTenant() throws Exception {
        MvcResult a = mvc.perform(get("/api/bom/demo/stream?count=2").header("X-Test-Tenant", "tenant-a"))
            .andExpect(request().asyncStarted()).andReturn();
        MvcResult b = mvc.perform(get("/api/bom/demo/stream?count=2").header("X-Test-Tenant", "tenant-b"))
            .andExpect(request().asyncStarted()).andReturn();

        String bodyA = completeAndReadBody(a);
        String bodyB = completeAndReadBody(b);

        assertTrue(bodyA.contains("tenant=tenant-a") && !bodyA.contains("tenant-b"), bodyA);
        assertTrue(bodyB.contains("tenant=tenant-b") && !bodyB.contains("tenant-a"), bodyB);
    }

    @Test
    void requestThreadIsCleanedWhenAsyncStarts_noTenantLeaksToNextRequest() throws Exception {
        MvcResult started = mvc.perform(get("/api/bom/demo/stream").header("X-Test-Tenant", "tenant-a"))
            .andExpect(request().asyncStarted())
            .andReturn();

        // 此刻相当于"请求线程已还回线程池、异步还没结束"：线程上不能残留租户
        assertNull(TenantContext.get(),
            "异步开始后请求线程必须清掉租户（afterConcurrentHandlingStarted），否则会泄漏给下一个请求");

        completeAndReadBody(started);
        assertNull(TenantContext.get(), "异步完成后同样必须是干净的");
    }

    @Test
    void tenantCapturedAtCallTime_survivesDeferredSubscriptionOnAThreadWithoutThreadLocal() {
        // 订阅发生在"没有租户 ThreadLocal"的线程上（例如延迟订阅、被别的组件转手再订阅）：
        // 自动传播在订阅时捕获不到任何东西，只有控制器同步段里显式 contextWrite 的租户能救场。
        TenantContext.set("tenant-a");
        var flux = new SseDemoController().stream(2);
        TenantContext.clear();

        String body = flux.map(e -> String.valueOf(e.data())).collectList().block().toString();

        assertTrue(body.contains("tenant=tenant-a"), "延迟订阅后租户丢失: " + body);
        assertFalse(body.contains("tenant=null"), body);
    }

    @Test
    void missingTenant_isRejectedWith401_andControllerNotInvoked() throws Exception {
        mvc.perform(get("/api/bom/demo/stream"))
            .andExpect(status().isUnauthorized())
            .andExpect(request().asyncNotStarted());
        assertNull(TenantContext.get());
    }

    @Test
    void invalidTenant_isRejectedWith401() throws Exception {
        mvc.perform(get("/api/bom/demo/stream").header("X-Test-Tenant", "bad tenant!"))
            .andExpect(status().isUnauthorized());
        assertNull(TenantContext.get());
    }

    @Test
    void countIsClampedToMax() throws Exception {
        MvcResult started = mvc.perform(get("/api/bom/demo/stream?count=9999").header("X-Test-Tenant", "tenant-a"))
            .andExpect(request().asyncStarted()).andReturn();

        String body = completeAndReadBody(started);

        long messages = Arrays.stream(body.split("\n")).filter(l -> l.equals("data:tenant=tenant-a")).count();
        assertEquals(SseDemoController.MAX_COUNT, messages);
    }

    /** 等流结束并取回完整响应体（SSE 的内容是流式写进响应里的）。 */
    private String completeAndReadBody(MvcResult started) throws Exception {
        started.getAsyncResult(10_000);
        mvc.perform(asyncDispatch(started));
        return started.getResponse().getContentAsString();
    }
}
