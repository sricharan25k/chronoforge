package com.chronoforge.worker;

import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.metrics.JobMetrics;
import com.chronoforge.repository.JobRepository;
import com.chronoforge.worker.HttpCallbackClient.CallbackException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class JobExecutor {

    private final JobRepository jobRepository;
    private final HttpCallbackClient httpCallbackClient;
    private final JobMetrics jobMetrics;

    /**
     * Executes a job asynchronously on the job-worker thread pool.
     * <p>
     * Called AFTER the locking transaction commits, so no DB transaction
     * is active when this runs. The job is already RUNNING in the DB.
     * <p>
     * Re-fetches the job to get a fresh managed entity and perform
     * the stale-dispatch guard check.
     */
    @Async("jobWorkerExecutor")
    public void execute(Job job) {
        UUID jobId = job.getId();
        log.info("Worker starting [id={}, type={}, thread={}]",
                jobId, job.getJobType(), Thread.currentThread().getName());

        // Re-fetch for fresh state — guards against stale woken-up workers
        Job freshJob = jobRepository.findById(jobId).orElse(null);
        if (freshJob == null) {
            log.warn("Job not found at execution time — skipping [id={}]", jobId);
            return;
        }

        // Guard: watchdog may have requeued this job before we started
        if (freshJob.getStatus() != JobStatus.RUNNING) {
            log.warn("Job no longer RUNNING [id={}, status={}] — skipping",
                    jobId, freshJob.getStatus());
            return;
        }

        Instant executionStart = Instant.now();

        try {
            httpCallbackClient.invoke(freshJob);
            jobMetrics.recordExecutionTime(freshJob.getJobType(), executionStart);
            handleSuccess(freshJob);

        } catch (CallbackException e) {
            jobMetrics.recordExecutionTime(freshJob.getJobType(), executionStart);
            handleFailure(freshJob, e.getMessage());

        } catch (Exception e) {
            log.error("Unexpected error executing job [id={}]", jobId, e);
            jobMetrics.recordExecutionTime(freshJob.getJobType(), executionStart);
            handleFailure(freshJob, "Unexpected error: " + e.getMessage());
        }
    }

    @Transactional
    public void handleSuccess(Job job) {
        if (job.getCronExpression() != null) {
            rescheduleRecurringJob(job);
            return;
        }
        job.markCompleted();
        jobRepository.save(job);
        jobMetrics.recordCompleted(job.getJobType());
        log.info("Job completed [id={}, type={}, attempts={}]",
                job.getId(), job.getJobType(), job.getAttemptCount());
    }

    /**
     * Failure handling — retry with exponential backoff or move to DEAD.
     * <p>
     * attemptCount was already incremented in markRunning(), so
     * hasRetriesLeft() correctly reflects remaining attempts.
     */
    @Transactional
    public void handleFailure(Job job, String errorMessage) {
        if (job.hasRetriesLeft()) {
            job.scheduleRetry(errorMessage);
            jobRepository.save(job);
            jobMetrics.recordRetry(job.getJobType());
            log.warn("Job failed — retry scheduled [id={}, attempt={}/{}, nextAt={}]",
                    job.getId(), job.getAttemptCount(), job.getMaxAttempts(), job.getScheduledAt());
        } else {
            job.markDead(errorMessage);
            jobRepository.save(job);
            jobMetrics.recordDead(job.getJobType());
            log.error("Job permanently dead [id={}, type={}, reason={}]",
                    job.getId(), job.getJobType(), job.getDeadReason());
        }
    }

    @Transactional
    public void rescheduleRecurringJob(Job job) {
        try {
            CronExpression cron = CronExpression.parse(job.getCronExpression());
            LocalDateTime nextFire = cron.next(LocalDateTime.now(ZoneOffset.UTC));

            if (nextFire == null) {
                log.warn("Cron expression has no future occurrences — completing [id={}]", job.getId());
                job.markCompleted();
            } else {
                job.setStatus(JobStatus.PENDING);
                job.setScheduledAt(nextFire.toInstant(ZoneOffset.UTC));
                job.setLeaseOwner(null);
                job.setLeaseExpiresAt(null);
                job.setAttemptCount(0); // reset for next cycle
                log.info("Cron job rescheduled [id={}, nextFire={}]", job.getId(), nextFire);
            }

            jobRepository.save(job);
            jobMetrics.recordCompleted(job.getJobType());

        } catch (IllegalArgumentException e) {
            log.error("Invalid cron expression [id={}, expr={}]", job.getId(), job.getCronExpression());
            job.markDead("Invalid cron expression: " + job.getCronExpression());
            jobRepository.save(job);
            jobMetrics.recordDead(job.getJobType());
        }
    }
}
