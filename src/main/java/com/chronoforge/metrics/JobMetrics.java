package com.chronoforge.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class JobMetrics {

    private static final String METRIC_SUBMITTED = "chronoforge_jobs_submitted_total";
    private static final String METRIC_COMPLETED = "chronoforge_jobs_completed_total";
    private static final String METRIC_RETRIED = "chronoforge_jobs_retried_total";
    private static final String METRIC_DEAD = "chronoforge_jobs_dead_total";
    private static final String METRIC_EXEC_TIME = "chronoforge_jobs_execution_seconds";
    private static final String METRIC_LEASE_EXP = "chronoforge_jobs_lease_expired_total";
    private static final String TAG_JOB_TYPE = "job_type";

    private final MeterRegistry registry;

    private final ConcurrentHashMap<String, Counter> submittedCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> completedCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> retriedCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> deadCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> leaseExpiredCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Timer> executionTimers = new ConcurrentHashMap<>();

    public JobMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordSubmitted(String jobType) {
        submittedCounters
                .computeIfAbsent(jobType, type -> Counter.builder(METRIC_SUBMITTED)
                        .description("Total jobs submitted")
                        .tag(TAG_JOB_TYPE, type)
                        .register(registry))
                .increment();
    }

    public void recordCompleted(String jobType) {
        completedCounters
                .computeIfAbsent(jobType, type -> Counter.builder(METRIC_COMPLETED)
                        .description("Total jobs completed successfully")
                        .tag(TAG_JOB_TYPE, type)
                        .register(registry))
                .increment();
    }

    public void recordRetry(String jobType) {
        retriedCounters
                .computeIfAbsent(jobType, type -> Counter.builder(METRIC_RETRIED)
                        .description("Total job retry attempts scheduled")
                        .tag(TAG_JOB_TYPE, type)
                        .register(registry))
                .increment();
    }

    public void recordDead(String jobType) {
        deadCounters
                .computeIfAbsent(jobType, type -> Counter.builder(METRIC_DEAD)
                        .description("Total jobs moved to DEAD status")
                        .tag(TAG_JOB_TYPE, type)
                        .register(registry))
                .increment();
    }

    public void recordLeaseExpired(String jobType) {
        leaseExpiredCounters
                .computeIfAbsent(jobType, type -> Counter.builder(METRIC_LEASE_EXP)
                        .description("Total jobs requeued due to expired lease")
                        .tag(TAG_JOB_TYPE, type)
                        .register(registry))
                .increment();
    }

    public void recordExecutionTime(String jobType, Instant startTime) {
        long elapsedMs = Duration.between(startTime, Instant.now()).toMillis();
        executionTimers
                .computeIfAbsent(jobType, type -> Timer.builder(METRIC_EXEC_TIME)
                        .description("Job execution duration including HTTP callback")
                        .tag(TAG_JOB_TYPE, type)
                        .publishPercentiles(0.5, 0.95, 0.99)
                        .publishPercentileHistogram()
                        .register(registry))
                .record(elapsedMs, TimeUnit.MILLISECONDS);
    }
}
