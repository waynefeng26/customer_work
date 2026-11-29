package com.richard.fyoung.bom.tenant;

import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.safety.tenant.TenantContextThreadLocalAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Hooks;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 固定"租户上下文跨线程传播"的契约。MyBatis 租户拦截器读的是 ThreadLocal，
 * 流式链路一旦切线程（boundedElastic / 模型回调线程）而租户没跟过去，阻塞的 DB 调用就会 fail-closed，
 * 更糟的是用错租户。
 */
class TenantContextPropagationTest {

    private String requestThread;

    @BeforeEach
    void setUp() {
        BomTenantContextPropagation.install();
        TenantContext.clear();
        requestThread = Thread.currentThread().getName();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        // 反面用例会关掉全局 Hook，必须还原，否则影响同 JVM 的其它测试
        BomTenantContextPropagation.install();
    }

    @Test
    void tenantIsVisibleOnAnotherThread_whenCapturedIntoReactorContext() {
        Flux<String> flux = Flux.just(1)
            .publishOn(Schedulers.boundedElastic())
            .map(i -> Thread.currentThread().getName() + "|" + TenantContext.get())
            .contextWrite(ctx -> ctx.put(TenantContextThreadLocalAccessor.KEY, "tenant-a"));

        String result = flux.blockFirst();

        String[] parts = result.split("\\|");
        assertNotEquals(requestThread, parts[0], "必须真的切到了别的线程，否则本测试什么也没证明");
        assertEquals("tenant-a", parts[1]);
    }

    @Test
    void tenantIsLostOnAnotherThread_whenAutomaticPropagationIsOff() {
        Hooks.disableAutomaticContextPropagation();

        // 即使已经 contextWrite 进 Reactor 上下文，没有 Hook 就没人把它还原成 ThreadLocal
        String result = Flux.just(1)
            .publishOn(Schedulers.boundedElastic())
            .map(i -> String.valueOf(TenantContext.get()))
            .contextWrite(ctx -> ctx.put(TenantContextThreadLocalAccessor.KEY, "tenant-a"))
            .blockFirst();

        assertEquals("null", result,
            "没装配传播时租户在新线程上为空——这就是 BomTenantContextPropagation.install() 存在的原因");
    }

    @Test
    void concurrentStreamsOfDifferentTenants_doNotBleedIntoEachOther() {
        List<Flux<String>> streams = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            String tenant = "tenant-" + (char) ('a' + t);
            streams.add(Flux.range(1, 50)
                .publishOn(Schedulers.boundedElastic())
                .map(i -> TenantContext.get() + "=" + tenant)
                .contextWrite(ctx -> ctx.put(TenantContextThreadLocalAccessor.KEY, tenant)));
        }

        List<String> all = Flux.merge(streams).collectList().block();

        assertEquals(400, all.size());
        all.forEach(pair -> {
            String[] kv = pair.split("=");
            assertEquals(kv[1], kv[0], "事件读到了别的租户: " + pair);
        });
    }

    @Test
    void requestThreadTenantIsNotModifiedByStream() {
        TenantContext.set("tenant-a");
        Flux.just(1)
            .publishOn(Schedulers.boundedElastic())
            .map(i -> TenantContext.get())
            .contextWrite(ctx -> ctx.put(TenantContextThreadLocalAccessor.KEY, "tenant-b"))
            .blockFirst();

        assertEquals("tenant-a", TenantContext.get(), "流在别的线程跑完后，调用线程自己的租户不能被改");
    }

    @Test
    void noTenantCaptured_meansNoTenantOnOtherThread() {
        String result = Flux.just(1)
            .publishOn(Schedulers.boundedElastic())
            .map(i -> String.valueOf(TenantContext.get()))
            .blockFirst();

        assertEquals("null", result);
        assertNull(TenantContext.get());
    }
}
