-- Executed by PostgreSQL container on first boot only
-- via /docker-entrypoint-initdb.d mechanism

-- Connect to the application database
\connect chronoforge

-- Ensure Flyway can create and manage schema objects
GRANT USAGE, CREATE ON SCHEMA public TO chronoforge;

-- Default privileges for future tables
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO chronoforge;

-- Default privileges for future sequences
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO chronoforge;