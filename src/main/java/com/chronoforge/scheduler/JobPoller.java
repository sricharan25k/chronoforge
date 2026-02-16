package com.chronoforge.scheduler;

import com.chronoforge.config.SchedulerProperties;
import com.chronoforge.domain.Job;
import com.chronoforge.repository.JobLockRepository;
import com.chronoforge.worker.JobExecutor;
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
public class JobPoller {

    private final JobLockRepository jobLockRepository;
    private final JobExecutor jobExecutor;
    private final SchedulerProperties props;

    /**
     * Main polling loop. Uses fixedDelay (not fixedRate) so cycles
     * don't pile up if the DB is slow.
     * <p>
     * NOT @Transactional — transaction lives inside pickAndLeaseBatch().
     * Execution happens after commit via @Async.
     */
    @Scheduled(fixedDelayString = "${chronoforge.scheduler.poll-interval-ms:2000}")
    public void poll() {
        log.debug("Polling for pending jobs [instance={}]", props.getWorkerInstanceId());
        try {
            List<Job> jobs = pickAndLeaseBatch();
            if (jobs.isEmpty()) {
                log.debug("No pending jobs found");
                return;
            }
            log.info("Picked {} job(s) for execution", jobs.size());
            jobs.forEach(this::dispatchToWorker);
        } catch (Exception e) {
            log.error("Error during job polling cycle", e);
        }
    }

    /**
     * CRITICAL TRANSACTION BOUNDARY:
     * <p>
     * 1. SELECT ... FOR UPDATE SKIP LOCKED  → row locks acquired
     * 2. markRunning() on each job          → dirty entities
     * 3. @Transactional commit              → UPDATE flushed, locks released
     * <p>
     * The lock and the status update are atomic within one transaction.
     * No other instance can grab these rows between SELECT and UPDATE.
     */
    @Transactional
    public List<Job> pickAndLeaseBatch() {
        Instant now = Instant.now();
        List<Job> jobs = jobLockRepository.pickPendingJobs(now, props.getBatchSize());

        for (Job job : jobs) {
            job.markRunning(props.getWorkerInstanceId(), props.getLeaseDurationSeconds());
            log.info("Leased job [id={}, type={}, attempt={}/{}]",
                    job.getId(), job.getJobType(), job.getAttemptCount(), job.getMaxAttempts());
        }

        // Hibernate dirty-checking flushes markRunning() changes on commit.
        // No explicit save() needed.
        return jobs;
    }

    /**
     * Dispatches AFTER the locking transaction commits.
     * If dispatch fails, lease watchdog recovers the job.
     */
    private void dispatchToWorker(Job job) {
        try {
            jobExecutor.execute(job);
        } catch (Exception e) {
            log.error("Failed to dispatch job [id={}] — lease watchdog will recover",
                    job.getId(), e);
        }
    }
}
