package com.chronoforge.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "jobs")
@Getter
@Setter
@NoArgsConstructor
public class Job {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "idempotency_key", unique = true)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private JobStatus status = JobStatus.PENDING;

    @Column(name = "job_type", nullable = false, length = 100)
    private String jobType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> payload;

    @Column(name = "callback_url", length = 2048)
    private String callbackUrl;

    // ── Scheduling ────────────────────────────────────────────────────────────

    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt = Instant.now();

    @Column(name = "cron_expression", length = 100)
    private String cronExpression;

    // ── Execution Tracking ────────────────────────────────────────────────────

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 3;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    // ── Lease (Crash Recovery) ────────────────────────────────────────────────

    @Column(name = "lease_owner", length = 255)
    private String leaseOwner;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    // ── Dead Letter ───────────────────────────────────────────────────────────

    @Column(name = "dead_reason", columnDefinition = "TEXT")
    private String deadReason;

    // ── Optimistic Locking ────────────────────────────────────────────────────

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    // ── Audit ─────────────────────────────────────────────────────────────────

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    // ── Domain Methods ────────────────────────────────────────────────────────

    public boolean hasRetriesLeft() {
        return attemptCount < maxAttempts;
    }

    /**
     * Exponential backoff: 2^attempt seconds, capped at 1 hour.
     */
    public Instant nextRetryAt() {
        long backoffSeconds = (long) Math.pow(2, attemptCount);
        long cappedSeconds = Math.min(backoffSeconds, 3600);
        return Instant.now().plusSeconds(cappedSeconds);
    }

    public void markRunning(String instanceId, int leaseDurationSeconds) {
        this.status = JobStatus.RUNNING;
        this.leaseOwner = instanceId;
        this.leaseExpiresAt = Instant.now().plusSeconds(leaseDurationSeconds);
        this.attemptCount++;
    }

    public void markCompleted() {
        this.status = JobStatus.COMPLETED;
        this.leaseOwner = null;
        this.leaseExpiresAt = null;
        this.lastError = null;
    }

    public void scheduleRetry(String errorMessage) {
        this.status = JobStatus.PENDING;
        this.lastError = errorMessage;
        this.scheduledAt = nextRetryAt();
        this.leaseOwner = null;
        this.leaseExpiresAt = null;
    }

    public void markDead(String errorMessage) {
        this.status = JobStatus.DEAD;
        this.lastError = errorMessage;
        this.deadReason = String.format(
                "Max attempts (%d) exhausted. Last error: %s", maxAttempts, errorMessage);
        this.leaseOwner = null;
        this.leaseExpiresAt = null;
    }

    /**
     * Requeues from an expired lease. Does NOT decrement attemptCount —
     * the attempt slot is consumed even if we don't know what happened.
     */
    public void requeueFromExpiredLease() {
        this.status = JobStatus.PENDING;
        this.scheduledAt = Instant.now();
        this.leaseOwner = null;
        this.leaseExpiresAt = null;
    }
}
