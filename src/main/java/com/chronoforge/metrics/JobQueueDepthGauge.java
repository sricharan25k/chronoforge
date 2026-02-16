package com.chronoforge.metrics;

import com.chronoforge.domain.JobStatus;
import com.chronoforge.repository.JobRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Component
@RequiredArgsConstructor
public class JobQueueDepthGauge {

    private final JobRepository jobRepository;
    private final MeterRegistry registry;

    // Cached counts — Prometheus reads these directly on each scrape.
    // We refresh every 15s to avoid DB load tied to scrape frequency.
    private final Map<String, AtomicLong> statusCounts = new ConcurrentHashMap<>();

    @PostConstruct
    public void registerGauges() {
        for (JobStatus status : JobStatus.values()) {
            AtomicLong counter = new AtomicLong(0L);
            statusCounts.put(status.name(), counter);

            Gauge.builder("chronoforge_jobs_queue_depth", counter, AtomicLong::get)
                    .description("Current number of jobs in each status")
                    .tag("status", status.name())
                    .register(registry);
        }
        log.info("Queue depth gauges registered for statuses: {}", statusCounts.keySet());
    }

    @Scheduled(fixedDelay = 15_000)
    public void refresh() {
        try {
            statusCounts.values().forEach(c -> c.set(0L));

            jobRepository.countByStatus().forEach(row -> {
                String statusName = row[0].toString();
                long count = ((Number) row[1]).longValue();
                AtomicLong gauge = statusCounts.get(statusName);
                if (gauge != null) {
                    gauge.set(count);
                }
            });

            log.debug("Queue depth gauges refreshed");
        } catch (Exception e) {
            log.error("Failed to refresh queue depth gauges", e);
        }
    }
}
