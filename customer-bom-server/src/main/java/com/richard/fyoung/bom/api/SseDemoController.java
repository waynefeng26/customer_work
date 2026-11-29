package com.richard.fyoung.bom.api;

import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.safety.tenant.TenantContextThreadLocalAccessor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/**
 * SSE 流式输出的最小示例（Spring MVC 返回 {@code Flux<ServerSentEvent>}），
 * 同时固定"租户上下文跨线程传播"的写法，后续 Agent 流式接口照此写。
 *
 * <p>每个事件在 {@code boundedElastic} 线程上读取 {@link TenantContext}——这与 Agent 流里
 * 阻塞的 MyBatis 调用所处的线程环境一致，租户拦截器靠的就是这个 ThreadLocal。</p>
 *
 * <p>写法要点（与 admin 的 {@code ChatController#stream} 一致）：</p>
 * <ol>
 *   <li>传播的前提是 {@code BomTenantContextPropagation.install()} 已执行（见 BomTenantWebConfig）；
 *       没有它，任何切线程的算子都读不到租户（测试 {@code TenantContextPropagationTest} 固定）。</li>
 *   <li>租户在<b>请求线程的同步段</b>先取出，再 {@code contextWrite} 进 Reactor 上下文。
 *       MVC 通常在请求线程上订阅，此时自动传播会捕获 ThreadLocal，所以这一步在常规路径上是冗余的；
 *       但一旦订阅被推迟到没有租户 ThreadLocal 的线程，它就是唯一的来源——
 *       租户丢了会 fail-closed 或用错租户，宁可冗余（测试
 *       {@code tenantCapturedAtCallTime_survivesDeferredSubscription...} 固定）。</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/bom/demo")
public class SseDemoController {

    static final int MAX_COUNT = 20;

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestParam(defaultValue = "3") int count) {
        int n = Math.max(1, Math.min(count, MAX_COUNT));
        String tenantId = TenantContext.get();

        Flux<ServerSentEvent<String>> events = Flux.range(1, n)
            .publishOn(Schedulers.boundedElastic())
            .map(i -> ServerSentEvent.<String>builder()
                .id(String.valueOf(i))
                .event("message")
                .data("tenant=" + TenantContext.get())
                .build())
            .concatWithValues(ServerSentEvent.<String>builder().event("done").data("[DONE]").build());

        return tenantId == null ? events
            : events.contextWrite(ctx -> ctx.put(TenantContextThreadLocalAccessor.KEY, tenantId));
    }
}
