package com.chronoforge.repository;

import com.chronoforge.domain.Job;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Repository
public class JobLockRepository {

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Picks up to {@code batchSize} PENDING jobs due for execution.
     * Acquires exclusive row locks via FOR UPDATE SKIP LOCKED.
     * <p>
     * Concurrent pollers skip already-locked rows instead of blocking,
     * ensuring each job is claimed by exactly one instance per cycle.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<Job> pickPendingJobs(Instant now, int batchSize) {
        return entityManager.createNativeQuery(
                        """
                                SELECT * FROM jobs
                                WHERE  status = 'PENDING'
                                  AND  scheduled_at <= :now
                                ORDER  BY scheduled_at ASC
                                LIMIT  :batchSize
                                FOR UPDATE SKIP LOCKED
                                """,
                        Job.class
                )
                .setParameter("now", now)
                .setParameter("batchSize", batchSize)
                .getResultList();
    }

    /**
     * Picks up to {@code batchSize} RUNNING jobs whose lease has expired.
     * Also uses FOR UPDATE SKIP LOCKED — concurrent watchdog instances
     * must not requeue the same expired lease twice.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<Job> pickExpiredLeases(Instant now, int batchSize) {
        return entityManager.createNativeQuery(
                        """
                                SELECT * FROM jobs
                                WHERE  status = 'RUNNING'
                                  AND  lease_expires_at < :now
                                ORDER  BY lease_expires_at ASC
                                LIMIT  :batchSize
                                FOR UPDATE SKIP LOCKED
                                """,
                        Job.class
                )
                .setParameter("now", now)
                .setParameter("batchSize", batchSize)
                .getResultList();
    }
}
