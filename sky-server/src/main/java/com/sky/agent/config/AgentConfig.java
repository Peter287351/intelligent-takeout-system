package com.sky.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * AI Agent 配置类
 * MiMoClient 通过 @Component + @Value 自动配置，无需额外 Bean
 */
@Configuration
@EnableAsync//开关
public class AgentConfig {

    /**
     * Agent 专用线程池
     * AI 生成一次要 10 秒左右，和普通异步任务隔离，避免互相拖累。
     * 线程名前缀设为 agent-，方便在日志里确认异步确实生效。
     * 队列满时用 CallerRunsPolicy 兜底：让提交方自己执行，不丢任务。
     */
    @Bean("agentAsyncExecutor")
    public Executor agentAsyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("agent-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
