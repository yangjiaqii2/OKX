package com.example.quant.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 独立多线调度器，防止长耗时市场扫描阻塞 Private WS 心跳与 30s 持仓保护轮询。
 */
@Configuration
public class SchedulingConfig {
    public static final int MIN_POOL_SIZE = 6;

    @Bean
    public TaskScheduler taskScheduler(@Value("${quant.scheduling.pool-size:8}") int configuredPoolSize) {
        int poolSize = Math.max(MIN_POOL_SIZE, configuredPoolSize);
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(poolSize);
        scheduler.setThreadNamePrefix("quant-sched-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(15);
        scheduler.initialize();
        return scheduler;
    }
}
