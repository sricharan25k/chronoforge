package com.chronoforge.scheduler;

import com.chronoforge.config.TestcontainersConfig;
import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import com.chronoforge.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class JobPollerConcurrencyTest {

    @Autowired
    JobPoller jobPoller;
    @Autowired
    JobRepository jobRepository;

    private static final int JOB_COUNT = 50;
    private static final int POLLER_COUNT = 5;

    @BeforeEach
    void cleanUp() {
        jobRepository.deleteAll();
    }

    /**
     * THE CRITICAL CONCURRENCY TEST.
     * <p>
     * Proves that FOR UPDATE SKIP LOCKED prevents duplicate job claims
     * under concurrent polling — the system's core correctness guarantee.
     * <p>
     * Setup:   50 PENDING jobs
     * Act:     5 threads all call pickAndLeaseBatch() simultaneously via CyclicBarrier
     * Assert:  Every job claimed exactly once, all RUNNING in DB
     *
     * @RepeatedTest(5): Race conditions are probabilistic. Five runs with
     * a fresh dataset each time eliminates luck from the results.
     */
    @RepeatedTest(5)
    @DisplayName("Concurrent pollers claim each job exactly once — no duplicates")
    void concurrentPollers_claimEachJobExactlyOnce() throws InterruptedException {
        // ── Arrange ──────────────────────────────────────────────────────────
        List<Job> jobs = new ArrayList<>();
        for (int i = 0; i < JOB_COUNT; i++) {
            Job job = new Job();
            job.setJobType("concurrency-test");
            job.setCallbackUrl("http://test.local/callback");
            job.setStatus(JobStatus.PENDING);
            job.setScheduledAt(Instant.now().minusSeconds(1));
            jobs.add(job);
        }
        jobRepository.saveAll(jobs);

        // ── Act: all threads start at the same instant ────────────────────
        ExecutorService executor = Executors.newFixedThreadPool(POLLER_COUNT);
        CyclicBarrier barrier = new CyclicBarrier(POLLER_COUNT);
        List<UUID> allClaimed = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(POLLER_COUNT);
        AtomicInteger errors = new AtomicInteger(0);

        for (int i = 0; i < POLLER_COUNT; i++) {
            executor.submit(() -> {
                try {
                    // Synchronize all threads to maximize contention
                    barrier.await(5, TimeUnit.SECONDS);

                    // Each simulated instance polls twice (as a real poller does)
                    List<Job> batch1 = jobPoller.pickAndLeaseBatch();
                    batch1.stream().map(Job::getId).forEach(allClaimed::add);

                    List<Job> batch2 = jobPoller.pickAndLeaseBatch();
                    batch2.stream().map(Job::getId).forEach(allClaimed::add);

                } catch (Exception e) {
                    errors.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        done.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        // ── Assert ────────────────────────────────────────────────────────
        assertThat(errors.get())
                .as("No thread should have encountered an exception")
                .isZero();

        assertThat(allClaimed)
                .as("Total claimed count must equal total inserted count")
                .hasSize(JOB_COUNT);

        // KEY ASSERTION: each job ID appears exactly once
        Map<UUID, Long> claimedCounts = allClaimed.stream()
                .collect(Collectors.groupingBy(id -> id, Collectors.counting()));

        claimedCounts.forEach((id, count) ->
                assertThat(count)
                        .as("Job %s was claimed %d times — expected exactly 1", id, count)
                        .isEqualTo(1L));

        // Verify DB state
        List<Job> runningInDb = jobRepository.findByStatus(JobStatus.RUNNING);
        assertThat(runningInDb).hasSize(JOB_COUNT);

        Set<UUID> runningIds = runningInDb.stream().map(Job::getId).collect(Collectors.toSet());
        assertThat(runningIds).containsExactlyInAnyOrderElementsOf(allClaimed);
    }
}
