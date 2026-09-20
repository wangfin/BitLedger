package com.bitledger.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 线程池配置
 */
@Configuration
public class ThreadPoolConfig {

    /**
     * AI 账单分类线程池：核心 2 / 最大 2，关闭时等待任务完成实现优雅关闭
     * <p>拒绝策略采用 {@code AbortPolicy}（快速失败）：队列满时拒绝提交并抛
     * {@code RejectedExecutionException}，由上层调用方转换为业务异常返回给前端，
     * 不再使用 CallerRunsPolicy（调用线程同步执行会阻塞请求线程、吞掉限流语义）。
     */
    @Bean(name = "aiClassifyExecutor")
    public ThreadPoolTaskExecutor aiClassifyExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("ai-classify-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

}