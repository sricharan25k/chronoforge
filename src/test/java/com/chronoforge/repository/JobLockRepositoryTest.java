package com.chronoforge.repository;

import com.chronoforge.config.TestcontainersConfig;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class JobLockRepositoryTest {

    @Autowired
    JobLockRepository jobLockRepository;
    @Autowired
    JobRepository jobRepository;
    @Autowired
    TransactionTemplate transactionTemplate;

    @BeforeEach
    void cleanUp() {
        jobRepository.deleteAll();
    }

    @Test
    @DisplayName("pickPendingJobs returns only PENDING jobs scheduled at or before now")
    void pickPendingJobs_returnsOnlyEligibleJobs() {
        Job dueNow = savedJob(j -> j.setScheduledAt(Instant.now().minusSeconds(10)));
        Job dueNow2 = savedJob(j -> j.setScheduledAt(Instant.now()));
        Job future = savedJob(j -> j.setScheduledAt(Instant.now().plusSeconds(300)));
        savedJob(j -> {
            j.setScheduledAt(Instant.now().minusSeconds(10));
            j.setStatus(JobStatus.RUNNING);
        });

        List<Job> picked = transactionTemplate.execute(s ->
                jobLockRepository.pickPendingJobs(Instant.now(), 10));

        assertThat(picked).hasSize(2);
        List<UUID> ids = picked.stream().map(Job::getId).toList();
        assertThat(ids).containsExactlyInAnyOrder(dueNow.getId(), dueNow2.getId());
        assertThat(ids).doesNotContain(future.getId());
    }

    @Test
    @DisplayName("pickPendingJobs respects batchSize limit")
    void pickPendingJobs_respectsBatchSize() {
        for (int i = 0; i < 20; i++) {
            savedJob(j -> j.setScheduledAt(Instant.now().minusSeconds(1)));
        }

        List<Job> picked = transactionTemplate.execute(s ->
                jobLockRepository.pickPendingJobs(Instant.now(), 5));

        assertThat(picked).hasSize(5);
    }

    @Test
    @DisplayName("pickPendingJobs returns empty when no jobs are due")
    void pickPendingJobs_emptyWhenNoJobsDue() {
        savedJob(j -> j.setScheduledAt(Instant.now().plusSeconds(3600)));

        List<Job> picked = transactionTemplate.execute(s ->
                jobLockRepository.pickPendingJobs(Instant.now(), 10));

        assertThat(picked).isEmpty();
    }

    @Test
    @DisplayName("pickExpiredLeases returns RUNNING jobs with expired lease")
    void pickExpiredLeases_returnsExpiredLeases() {
        Job expired = savedJob(j -> {
            j.setStatus(JobStatus.RUNNING);
            j.setLeaseOwner("dead-worker");
            j.setLeaseExpiresAt(Instant.now().minusSeconds(60));
        });
        savedJob(j -> {
            j.setStatus(JobStatus.RUNNING);
            j.setLeaseOwner("healthy-worker");
            j.setLeaseExpiresAt(Instant.now().plusSeconds(30));
        });
        savedJob(j -> j.setScheduledAt(Instant.now().minusSeconds(5)));

        List<Job> expiredLeases = transactionTemplate.execute(s ->
                jobLockRepository.pickExpiredLeases(Instant.now(), 10));

        assertThat(expiredLeases).hasSize(1);
        assertThat(expiredLeases.get(0).getId()).isEqualTo(expired.getId());
    }

    @Test
    @DisplayName("pickExpiredLeases returns empty when all leases are active")
    void pickExpiredLeases_emptyWhenAllActive() {
        savedJob(j -> {
            j.setStatus(JobStatus.RUNNING);
            j.setLeaseOwner("healthy-worker");
            j.setLeaseExpiresAt(Instant.now().plusSeconds(25));
        });

        List<Job> expiredLeases = transactionTemplate.execute(s ->
                jobLockRepository.pickExpiredLeases(Instant.now(), 10));

        assertThat(expiredLeases).isEmpty();
    }

    private Job savedJob(Consumer<Job> customizer) {
        Job job = new Job();
        job.setJobType("test-job");
        job.setCallbackUrl("http://test-callback.local/jobs");
        job.setStatus(JobStatus.PENDING);
        job.setScheduledAt(Instant.now());
        customizer.accept(job);
        return jobRepository.save(job);
    }
}
