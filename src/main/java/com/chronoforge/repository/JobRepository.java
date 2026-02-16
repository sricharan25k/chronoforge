package com.chronoforge.repository;

import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface JobRepository extends JpaRepository<Job, UUID> {

    Optional<Job> findByIdempotencyKey(String idempotencyKey);

    List<Job> findByStatus(JobStatus status);

    @Query("""
            SELECT j FROM Job j
            WHERE j.status = 'RUNNING'
              AND j.leaseExpiresAt < :now
            """)
    List<Job> findExpiredLeases(@Param("now") Instant now);

    @Query("""
            SELECT j.status, COUNT(j)
            FROM Job j
            GROUP BY j.status
            """)
    List<Object[]> countByStatus();
}
