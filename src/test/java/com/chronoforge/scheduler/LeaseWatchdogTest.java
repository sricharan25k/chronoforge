package com.chronoforge.scheduler;

import com.chronoforge.config.TestcontainersConfig;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class LeaseWatchdogTest {

    @Autowired
    LeaseWatchdog leaseWatchdog;
    @Autowired
    JobRepository jobRepository;

    @BeforeEach
    void cleanUp() {
        jobRepository.deleteAll();
    }

    @Test
    @DisplayName("Watchdog requeues RUNNING job with expired lease to PENDING")
    void watchdog_requeuesExpiredLease_toPending() {
        Job job = runningJob(1, 3, Instant.now().minusSeconds(60));

        int requeued = leaseWatchdog.scanAndRequeue();

        assertThat(requeued).isEqualTo(1);
        Job refreshed = jobRepository.findById(job.getId()).orElseThrow();
        assertThat(refreshed.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(refreshed.getLeaseOwner()).isNull();
        assertThat(refreshed.getLeaseExpiresAt()).isNull();
        assertThat(refreshed.getAttemptCount()).isEqualTo(1); // not decremented
    }

    @Test
    @DisplayName("Watchdog moves to DEAD when no retries remain after lease expiry")
    void watchdog_movesToDead_whenNoRetriesLeft() {
        Job job = runningJob(3, 3, Instant.now().minusSeconds(60));

        leaseWatchdog.scanAndRequeue();

        Job refreshed = jobRepository.findById(job.getId()).orElseThrow();
        assertThat(refreshed.getStatus()).isEqualTo(JobStatus.DEAD);
        assertThat(refreshed.getDeadReason()).isNotBlank();
        assertThat(refreshed.getLeaseOwner()).isNull();
    }

    @Test
    @DisplayName("Watchdog does not touch RUNNING jobs with active leases")
    void watchdog_ignoresActiveLeases() {
        runningJob(1, 3, Instant.now().plusSeconds(25));

        int requeued = leaseWatchdog.scanAndRequeue();

        assertThat(requeued).isZero();
    }

    @Test
    @DisplayName("Watchdog processes multiple expired leases in one scan")
    void watchdog_processesMultipleExpiredLeases() {
        for (int i = 0; i < 3; i++) {
            runningJob(1, 3, Instant.now().minusSeconds(60 + i * 10));
        }
        runningJob(1, 3, Instant.now().plusSeconds(20)); // active — must not be touched

        int requeued = leaseWatchdog.scanAndRequeue();

        assertThat(requeued).isEqualTo(3);
        assertThat(jobRepository.findByStatus(JobStatus.PENDING)).hasSize(3);
        assertThat(jobRepository.findByStatus(JobStatus.RUNNING)).hasSize(1);
    }

    private Job runningJob(int attemptCount, int maxAttempts, Instant leaseExpiresAt) {
        Job job = new Job();
        job.setJobType("watchdog-test");
        job.setCallbackUrl("http://test.local");
        job.setStatus(JobStatus.RUNNING);
        job.setLeaseOwner("dead-worker");
        job.setLeaseExpiresAt(leaseExpiresAt);
        job.setAttemptCount(attemptCount);
        job.setMaxAttempts(maxAttempts);
        job.setScheduledAt(Instant.now().minusSeconds(10));
        return jobRepository.save(job);
    }
}
