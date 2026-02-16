package com.chronoforge.api;

import com.chronoforge.api.dto.JobSubmitRequest;
import com.chronoforge.api.exception.JobNotFoundException;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.metrics.JobMetrics;
import com.chronoforge.repository.JobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobService {

    private final JobRepository jobRepository;
    private final JobMetrics jobMetrics;

    /**
     * Submits a new job with idempotency enforcement.
     * <p>
     * Idempotency flow:
     * 1. If idempotencyKey present → check for existing job
     * 2. If found → return existing (no new row)
     * 3. If not found → create new job
     * 4. Race condition → DB unique index rejects second insert → 409
     *
     * @Transactional makes the find + save atomic.
     */
    @Transactional
    public Job submit(JobSubmitRequest request) {
        // Idempotency check
        if (request.getIdempotencyKey() != null) {
            var existing = jobRepository.findByIdempotencyKey(request.getIdempotencyKey());
            if (existing.isPresent()) {
                log.info("Idempotent submission — returning existing job [key={}, id={}]",
                        request.getIdempotencyKey(), existing.get().getId());
                return existing.get();
            }
        }

        // Mutual exclusivity
        if (request.getCronExpression() != null && request.getDelaySeconds() != null) {
            throw new IllegalArgumentException("cronExpression and delaySeconds are mutually exclusive");
        }

        // Validate cron expression upfront for immediate client feedback
        if (request.getCronExpression() != null) {
            validateCronExpression(request.getCronExpression());
        }

        Job job = new Job();
        job.setJobType(request.getJobType());
        job.setPayload(request.getPayload());
        job.setCallbackUrl(request.getCallbackUrl());
        job.setIdempotencyKey(request.getIdempotencyKey());
        job.setMaxAttempts(request.getMaxAttempts() != null ? request.getMaxAttempts() : 3);
        job.setStatus(JobStatus.PENDING);

        if (request.getCronExpression() != null) {
            job.setCronExpression(request.getCronExpression());
            job.setScheduledAt(computeFirstCronFire(request.getCronExpression()));
        } else if (request.getDelaySeconds() != null && request.getDelaySeconds() > 0) {
            job.setScheduledAt(Instant.now().plusSeconds(request.getDelaySeconds()));
        } else {
            job.setScheduledAt(Instant.now());
        }

        Job saved = jobRepository.save(job);
        jobMetrics.recordSubmitted(saved.getJobType());

        log.info("Job submitted [id={}, type={}, scheduledAt={}, cron={}]",
                saved.getId(), saved.getJobType(), saved.getScheduledAt(), saved.getCronExpression());

        return saved;
    }

    @Transactional(readOnly = true)
    public Job getById(UUID id) {
        return jobRepository.findById(id)
                .orElseThrow(() -> new JobNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Job> getByStatus(JobStatus status) {
        return jobRepository.findByStatus(status);
    }

    @Transactional(readOnly = true)
    public List<Job> getAll() {
        return jobRepository.findAll();
    }

    @Transactional(readOnly = true)
    public boolean existsByIdempotencyKey(String key) {
        return jobRepository.findByIdempotencyKey(key).isPresent();
    }

    /**
     * Cancels a PENDING job. RUNNING/COMPLETED/DEAD jobs cannot be cancelled.
     */
    @Transactional
    public void cancel(UUID id) {
        Job job = jobRepository.findById(id)
                .orElseThrow(() -> new JobNotFoundException(id));

        if (job.getStatus() != JobStatus.PENDING) {
            throw new IllegalArgumentException(String.format(
                    "Cannot cancel job in status %s — only PENDING jobs can be cancelled",
                    job.getStatus()));
        }

        jobRepository.delete(job);
        log.info("Job cancelled [id={}, type={}]", job.getId(), job.getJobType());
    }

    private void validateCronExpression(String expression) {
        try {
            CronExpression.parse(expression);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Invalid cron expression '" + expression + "': " + e.getMessage());
        }
    }

    private Instant computeFirstCronFire(String expression) {
        CronExpression cron = CronExpression.parse(expression);
        LocalDateTime next = cron.next(LocalDateTime.now(ZoneOffset.UTC));
        if (next == null) {
            throw new IllegalArgumentException(
                    "Cron expression '" + expression + "' has no future occurrences");
        }
        return next.toInstant(ZoneOffset.UTC);
    }
}
