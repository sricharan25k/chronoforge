package com.chronoforge.worker;

import com.chronoforge.config.TestcontainersConfig;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class JobExecutorTest {

    @Autowired
    JobExecutor jobExecutor;
    @Autowired
    JobRepository jobRepository;

    @MockBean
    HttpCallbackClient httpCallbackClient;

    @BeforeEach
    void setUp() {
        jobRepository.deleteAll();
        reset(httpCallbackClient);
    }

    @Test
    @DisplayName("Successful callback marks job COMPLETED")
    void execute_onSuccess_marksCompleted() {
        Job job = runningJob(1, 3);
        doNothing().when(httpCallbackClient).invoke(any());

        jobExecutor.execute(job);

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            Job updated = jobRepository.findById(job.getId()).orElseThrow();
            assertThat(updated.getStatus()).isEqualTo(JobStatus.COMPLETED);
            assertThat(updated.getLeaseOwner()).isNull();
            assertThat(updated.getLeaseExpiresAt()).isNull();
        });
    }

    @Test
    @DisplayName("Callback failure with retries left schedules retry with backoff")
    void execute_onFailure_withRetriesLeft_schedulesRetry() {
        Job job = runningJob(1, 3);
        doThrow(new HttpCallbackClient.CallbackException("503 Service Unavailable",
                new RuntimeException()))
                .when(httpCallbackClient).invoke(any());

        Instant before = Instant.now();
        jobExecutor.execute(job);

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            Job updated = jobRepository.findById(job.getId()).orElseThrow();
            assertThat(updated.getStatus()).isEqualTo(JobStatus.PENDING);
            assertThat(updated.getLastError()).contains("503");
            assertThat(updated.getScheduledAt()).isAfter(before);
            assertThat(updated.getLeaseOwner()).isNull();
        });
    }

    @Test
    @DisplayName("Callback failure with no retries left marks job DEAD")
    void execute_onFailure_noRetriesLeft_marksDead() {
        Job job = runningJob(3, 3);
        doThrow(new HttpCallbackClient.CallbackException("Permanent failure",
                new RuntimeException()))
                .when(httpCallbackClient).invoke(any());

        jobExecutor.execute(job);

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            Job updated = jobRepository.findById(job.getId()).orElseThrow();
            assertThat(updated.getStatus()).isEqualTo(JobStatus.DEAD);
            assertThat(updated.getDeadReason()).contains("Max attempts");
            assertThat(updated.getLeaseOwner()).isNull();
        });
    }

    @Test
    @DisplayName("Executor skips job that is no longer RUNNING — stale dispatch guard")
    void execute_skipsJob_whenNoLongerRunning() {
        // Simulate job requeued by watchdog before worker started
        Job job = new Job();
        job.setJobType("stale-test");
        job.setCallbackUrl("http://test.local");
        job.setStatus(JobStatus.PENDING); // not RUNNING
        job.setScheduledAt(Instant.now());
        job.setAttemptCount(1);
        job.setMaxAttempts(3);
        jobRepository.save(job);

        jobExecutor.execute(job);

        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                verify(httpCallbackClient, never()).invoke(any()));

        Job unchanged = jobRepository.findById(job.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(JobStatus.PENDING);
    }

    private Job runningJob(int attemptCount, int maxAttempts) {
        Job job = new Job();
        job.setJobType("test-job");
        job.setCallbackUrl("http://test.local/callback");
        job.setStatus(JobStatus.RUNNING);
        job.setLeaseOwner("test-instance");
        job.setLeaseExpiresAt(Instant.now().plusSeconds(30));
        job.setAttemptCount(attemptCount);
        job.setMaxAttempts(maxAttempts);
        job.setScheduledAt(Instant.now().minusSeconds(5));
        return jobRepository.save(job);
    }
}
