package com.chronoforge.api.dto;

import com.chronoforge.domain.Job;
import com.chronoforge.domain.JobStatus;
import lombok.Getter;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Getter
public class JobStatusResponse {

    private final UUID id;
    private final String jobType;
    private final JobStatus status;
    private final Map<String, Object> payload;
    private final String callbackUrl;
    private final String idempotencyKey;
    private final Instant scheduledAt;
    private final String cronExpression;
    private final int attemptCount;
    private final int maxAttempts;
    private final String lastError;
    private final String deadReason;
    private final Instant createdAt;
    private final Instant updatedAt;

    // Lease fields (leaseOwner, leaseExpiresAt) intentionally excluded —
    // internal implementation detail, not part of the API contract.

    private JobStatusResponse(Job job) {
        this.id = job.getId();
        this.jobType = job.getJobType();
        this.status = job.getStatus();
        this.payload = job.getPayload();
        this.callbackUrl = job.getCallbackUrl();
        this.idempotencyKey = job.getIdempotencyKey();
        this.scheduledAt = job.getScheduledAt();
        this.cronExpression = job.getCronExpression();
        this.attemptCount = job.getAttemptCount();
        this.maxAttempts = job.getMaxAttempts();
        this.lastError = job.getLastError();
        this.deadReason = job.getDeadReason();
        this.createdAt = job.getCreatedAt();
        this.updatedAt = job.getUpdatedAt();
    }

    public static JobStatusResponse from(Job job) {
        return new JobStatusResponse(job);
    }
}
