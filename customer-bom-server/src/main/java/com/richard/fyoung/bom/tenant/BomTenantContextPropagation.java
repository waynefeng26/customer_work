package com.richard.fyoung.bom.tenant;

import com.richard.fyoung.customerwork.safety.tenant.TenantContextThreadLocalAccessor;
import io.micrometer.context.ContextRegistry;
import reactor.core.publisher.Hooks;

/**
 * 把 {@code TenantContext}（ThreadLocal）接入 Reactor 自动上下文传播。
 *
 * <p><b>为什么 BOM 必须自己装配</b>：starter 的 {@code TenantConfig} 只在
 * {@code customer-work.tenant.enabled=true} 时才注册，而 BOM 的租户开关是
 * {@code bom.tenant.enabled}。只开 BOM 的开关、不装配传播，结果是租户拦截器已经在过滤 SQL，
 * 但流式链路一切线程（{@code publishOn(boundedElastic)}、模型回调线程）租户就丢了，
 * 阻塞的 MyBatis 调用会 fail-closed。</p>
 *
 * <p>二者缺一不可：只注册 Accessor 不开 Hook，跨线程照样丢租户；
 * 只开 Hook 不注册 Accessor，则没有任何 ThreadLocal 被传播。</p>
 *
 * <p>Hook 是 JVM 全局的，且重复调用是幂等的。</p>
 */
public final class BomTenantContextPropagation {

    private BomTenantContextPropagation() {
    }

    public static void install() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(new TenantContextThreadLocalAccessor());
        Hooks.enableAutomaticContextPropagation();
    }
}
