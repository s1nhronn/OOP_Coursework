package com.aggregator.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class PollingExecutionConfig {

    private static final Duration WORKER_KEEP_ALIVE = Duration.ofSeconds(60);

    @Bean(name = "pollingTimerExecutor", destroyMethod = "shutdownGracefully")
    public ScheduledExecutorService pollingTimerExecutor(AggregatorProperties properties) {
        Duration shutdownTimeout = properties.polling().shutdownAwaitTimeout();
        return new GracefulScheduledThreadPoolExecutor(1, namedThreadFactory("polling-timer"), shutdownTimeout);
    }

    @Bean(name = "pollingWorkerExecutor", destroyMethod = "shutdownGracefully")
    public ThreadPoolExecutor pollingWorkerExecutor(AggregatorProperties properties) {
        int maxConcurrency = properties.polling().maxConcurrency();
        Duration shutdownTimeout = properties.polling().shutdownAwaitTimeout();
        return new GracefulThreadPoolExecutor(
                maxConcurrency,
                maxConcurrency,
                WORKER_KEEP_ALIVE,
                namedThreadFactory("polling-worker"),
                shutdownTimeout);
    }

    private static ThreadFactory namedThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(0);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
    }

    private static void shutdownExecutorGracefully(ExecutorService executor, Duration timeout) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    static final class GracefulScheduledThreadPoolExecutor extends ScheduledThreadPoolExecutor {

        private final Duration shutdownTimeout;

        GracefulScheduledThreadPoolExecutor(int corePoolSize, ThreadFactory threadFactory, Duration shutdownTimeout) {
            super(corePoolSize, threadFactory);
            this.shutdownTimeout = shutdownTimeout;
            setRemoveOnCancelPolicy(true);
        }

        public void shutdownGracefully() {
            shutdownExecutorGracefully(this, shutdownTimeout);
        }
    }

    static final class GracefulThreadPoolExecutor extends ThreadPoolExecutor {

        private final Duration shutdownTimeout;

        GracefulThreadPoolExecutor(
                int corePoolSize,
                int maximumPoolSize,
                Duration keepAlive,
                ThreadFactory threadFactory,
                Duration shutdownTimeout) {
            super(corePoolSize, maximumPoolSize, keepAlive.toMillis(), TimeUnit.MILLISECONDS,
                    new LinkedBlockingQueue<>(), threadFactory);
            this.shutdownTimeout = shutdownTimeout;
            allowCoreThreadTimeOut(true);
        }

        public void shutdownGracefully() {
            shutdownExecutorGracefully(this, shutdownTimeout);
        }
    }
}
