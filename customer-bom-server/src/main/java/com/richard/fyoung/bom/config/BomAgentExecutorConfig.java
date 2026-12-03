package com.richard.fyoung.bom.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * BOM Agent 异步执行线程池配置。
 *
 * <p>替代原 {@code BomWorkerScheduler} 的 @Scheduled 轮询模式。
 * 每个 BOM 转换任务在独立线程中运行一个 ReActAgent 实例。</p>
 *
 * <p>线程池大小 = 同时可处理的任务数量。Agent 执行期间会调用 LLM 和匹配服务，
 * 大部分时间在等待 IO，所以线程数可以比 CPU 核数大。</p>
 *
 * <p>线程池参数从 {@link BomProperties} 读取，支持配置文件调整。</p>
 */
@Configuration
@EnableAsync
@RequiredArgsConstructor
public class BomAgentExecutorConfig {

    private final BomProperties bomProperties;

    @Bean("bomAgentExecutor")
    public Executor bomAgentExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(bomProperties.getAgentPoolCoreSize());
        executor.setMaxPoolSize(bomProperties.getAgentPoolMaxSize());
        executor.setQueueCapacity(bomProperties.getAgentPoolQueueCapacity());
        executor.setThreadNamePrefix("bom-agent-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(bomProperties.getAgentPoolAwaitTerminationSeconds());
        executor.initialize();
        return executor;
    }
}
