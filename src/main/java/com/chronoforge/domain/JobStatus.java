package com.chronoforge.domain;

/**
 * Represents the lifecycle state of a Job.
 * <p>
 * Transitions:
 * PENDING  → RUNNING   (poller acquires lease)
 * RUNNING  → COMPLETED (worker success)
 * RUNNING  → PENDING   (worker failure, retries remaining)
 * RUNNING  → DEAD      (worker failure, max retries exhausted)
 * RUNNING  → PENDING   (watchdog requeues expired lease)
 */
public enum JobStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    DEAD
}
