package com.chronoforge.scheduler;

import com.chronoforge.config.SchedulerProperties;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.metrics.JobMetrics;
import com.chronoforge.repository.JobLockRepository;
import com.chronoforge.repository.JobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class LeaseWatchdog {

    private final JobLockRepository jobLockRepository;
    private final JobRepository jobRepository;
    private final JobMetrics jobMetrics;
    private final SchedulerProperties props;

    /**
     * Scans for crashed workers every 10 seconds.
     * fixedDelay prevents overlapping scans under DB load.
     */
    @Scheduled(fixedDelay = 10_000)
    public void scan() {
        log.debug("LeaseWatchdog scanning [instance={}]", props.getWorkerInstanceId());
        try {
            int requeued = scanAndRequeue();
            if (requeued > 0) {
                log.info("LeaseWatchdog requeued {} expired lease(s)", requeued);
            }
        } catch (Exception e) {
            log.error("LeaseWatchdog error during scan", e);
        }
    }

    /**
     * Finds expired leases (via FOR UPDATE SKIP LOCKED) and either
     * requeues them to PENDING or moves them to DEAD.
     * <p>
     * All changes committed in one transaction — concurrent watchdog
     * instances skip locked rows and don't process the same lease twice.
     */
    @Transactional
    public int scanAndRequeue() {
        Instant now = Instant.now();
        List<Job> expiredJobs = jobLockRepository.pickExpiredLeases(now, props.getBatchSize());

        if (expiredJobs.isEmpty()) {
            return 0;
        }

        log.warn("Found {} expired lease(s)", expiredJobs.size());

        for (Job job : expiredJobs) {
            processExpiredLease(job, now);
        }

        jobRepository.saveAll(expiredJobs);
        return expiredJobs.size();
    }

    /**
     * Evaluates one expired lease.
     * <p>
     * We do NOT decrement attemptCount — the attempt slot is consumed even
     * if we can't confirm whether the callback was invoked. This prevents
     * infinite crash-loop retries on jobs that consistently OOM workers.
     */
    private void processExpiredLease(Job job, Instant now) {
        long leaseAgeSeconds = now.getEpochSecond() -
                (job.getLeaseExpiresAt() != null
                        ? job.getLeaseExpiresAt().getEpochSecond()
                        : now.getEpochSecond());

        log.warn("Expired lease [id={}, type={}, owner={}, expiredAgo={}s, attempt={}/{}]",
                job.getId(), job.getJobType(), job.getLeaseOwner(),
                leaseAgeSeconds, job.getAttemptCount(), job.getMaxAttempts());

        if (job.hasRetriesLeft()) {
            job.requeueFromExpiredLease();
            jobMetrics.recordLeaseExpired(job.getJobType());
            jobMetrics.recordRetry(job.getJobType());

            log.info("Requeued job from expired lease [id={}, remainingAttempts={}]",
                    job.getId(), job.getMaxAttempts() - job.getAttemptCount());
        } else {
            String deadReason = String.format(
                    "Lease expired after max attempts (%d). Last known owner: %s. Lease expired at: %s",
                    job.getMaxAttempts(), job.getLeaseOwner(), job.getLeaseExpiresAt());

            job.setStatus(JobStatus.DEAD);
            job.setDeadReason(deadReason);
            job.setLeaseOwner(null);
            job.setLeaseExpiresAt(null);

            jobMetrics.recordLeaseExpired(job.getJobType());
            jobMetrics.recordDead(job.getJobType());

            log.error("Job moved to DEAD via lease expiry [id={}, reason={}]",
                    job.getId(), deadReason);
        }
    }
}
