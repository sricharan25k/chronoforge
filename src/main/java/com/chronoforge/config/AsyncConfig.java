package com.chronoforge.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class AsyncConfig implements AsyncConfigurer {

    private final SchedulerProperties props;

    /**
     * Worker thread pool for @Async job execution.
     * <p>
     * Sizing:
     * - corePoolSize  = batchSize  (handle full batch immediately)
     * - maxPoolSize   = batchSize * 2 (burst headroom)
     * - queueCapacity = batchSize * 4 (bounded — prevents unbounded growth)
     * <p>
     * When queue is full, the calling thread blocks until space is available,
     * creating natural backpressure on the poller.
     */
    @Bean(name = "jobWorkerExecutor")
    public Executor jobWorkerExecutor() {
        int batchSize = props.getBatchSize();

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(batchSize);
        executor.setMaxPoolSize(batchSize * 2);
        executor.setQueueCapacity(batchSize * 4);
        executor.setThreadNamePrefix("job-worker-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);

        // Block caller (poller thread) when queue is full — natural backpressure
        executor.setRejectedExecutionHandler((runnable, pool) -> {
            log.warn("Job worker queue full — applying backpressure on poller thread");
            try {
                pool.getQueue().put(runnable);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RejectedExecutionException("Worker queue blocked and interrupted", e);
            }
        });

        executor.initialize();
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return jobWorkerExecutor();
    }
}
