-- =============================================================================
-- V1: Initial schema for ChronoForge job scheduler
-- =============================================================================

CREATE TABLE IF NOT EXISTS jobs (
    id               UUID         NOT NULL DEFAULT gen_random_uuid(),
    idempotency_key  VARCHAR(255),
    status           VARCHAR(50)  NOT NULL DEFAULT 'PENDING',
    job_type         VARCHAR(100) NOT NULL,
    payload          JSONB,
    callback_url     VARCHAR(2048),

    -- Scheduling
    scheduled_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    cron_expression  VARCHAR(100),

    -- Execution tracking
    attempt_count    INT          NOT NULL DEFAULT 0,
    max_attempts     INT          NOT NULL DEFAULT 3,
    last_error       TEXT,

    -- Lease
    lease_owner      VARCHAR(255),
    lease_expires_at TIMESTAMPTZ,

    -- Dead letter
    dead_reason      TEXT,

    -- Optimistic locking
    version          BIGINT       NOT NULL DEFAULT 0,

    -- Audit
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT pk_jobs PRIMARY KEY (id),
    CONSTRAINT chk_jobs_status CHECK (
        status IN ('PENDING', 'RUNNING', 'COMPLETED', 'DEAD')
    ),
    CONSTRAINT chk_max_attempts  CHECK (max_attempts >= 1),
    CONSTRAINT chk_attempt_count CHECK (attempt_count >= 0)
);

-- =============================================================================
-- INDEXES
-- =============================================================================

-- PRIMARY POLLING INDEX
-- Partial index — only indexes PENDING rows.
-- Jobs leave this index automatically when they move to RUNNING/COMPLETED/DEAD.
CREATE INDEX idx_jobs_polling
    ON jobs (scheduled_at ASC)
    WHERE status = 'PENDING';

-- WATCHDOG INDEX
-- Only indexes RUNNING rows — keeps it small.
CREATE INDEX idx_jobs_lease_expiry
    ON jobs (lease_expires_at ASC)
    WHERE status = 'RUNNING';

-- IDEMPOTENCY LOOKUP
-- Partial unique index — allows multiple NULL values (non-idempotent jobs).
CREATE UNIQUE INDEX idx_jobs_idempotency
    ON jobs (idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- STATUS FILTER (REST API listing + metrics)
CREATE INDEX idx_jobs_status
    ON jobs (status, created_at DESC);

-- =============================================================================
-- UPDATED_AT TRIGGER
-- Belt-and-suspenders alongside JPA @PreUpdate.
-- Ensures updated_at is correct for direct SQL updates (watchdog, etc.).
-- =============================================================================

CREATE OR REPLACE FUNCTION update_updated_at_column()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_jobs_updated_at
    BEFORE UPDATE ON jobs
    FOR EACH ROW
    EXECUTE FUNCTION update_updated_at_column();
