-- PC Link backend schema v1.
-- Portable between PostgreSQL and H2 (MODE=PostgreSQL): UUIDs are generated in Java,
-- timestamps are TIMESTAMP WITH TIME ZONE, no vendor-specific functions.
-- Flyway migrations are append-only: never edit this file after it has been applied.

CREATE TABLE users (
    id                UUID PRIMARY KEY,
    email             VARCHAR(320) NOT NULL,
    password_hash     VARCHAR(255) NOT NULL,
    display_name      VARCHAR(64)  NOT NULL,
    locale            VARCHAR(16)  NOT NULL,
    email_verified    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    password_changed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_users_email UNIQUE (email)
);

CREATE TABLE user_sessions (
    id            UUID PRIMARY KEY,
    user_id       UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    device_name   VARCHAR(128) NOT NULL,
    platform      VARCHAR(32)  NOT NULL,
    ip_address    VARCHAR(64),
    user_agent    VARCHAR(255),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at    TIMESTAMP WITH TIME ZONE,
    revoke_reason VARCHAR(64)
);
CREATE INDEX idx_user_sessions_user ON user_sessions (user_id);

CREATE TABLE refresh_tokens (
    id          UUID PRIMARY KEY,
    session_id  UUID NOT NULL REFERENCES user_sessions (id) ON DELETE CASCADE,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  VARCHAR(64) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at     TIMESTAMP WITH TIME ZONE,
    revoked_at  TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_refresh_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX idx_refresh_tokens_session ON refresh_tokens (session_id);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_tokens_expires ON refresh_tokens (expires_at);

CREATE TABLE email_tokens (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    purpose     VARCHAR(32) NOT NULL,
    token_hash  VARCHAR(64) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at     TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_email_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX idx_email_tokens_user ON email_tokens (user_id);
CREATE INDEX idx_email_tokens_expires ON email_tokens (expires_at);

CREATE TABLE devices (
    id                 UUID PRIMARY KEY,
    owner_id           UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name               VARCHAR(64)  NOT NULL,
    hostname           VARCHAR(255) NOT NULL,
    os_version         VARCHAR(255),
    manufacturer       VARCHAR(255),
    model              VARCHAR(255),
    agent_version      VARCHAR(64),
    fingerprint        VARCHAR(64)  NOT NULL,
    unattended_access  BOOLEAN      NOT NULL DEFAULT FALSE,
    mac_addresses      VARCHAR(1024),
    tailscale_ip       VARCHAR(64),
    paired_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    last_seen_at       TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_devices_owner ON devices (owner_id);

CREATE TABLE device_credentials (
    id          UUID PRIMARY KEY,
    device_id   UUID NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    public_key  VARCHAR(512) NOT NULL,
    fingerprint VARCHAR(64)  NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at  TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_device_credentials_device ON device_credentials (device_id);

CREATE TABLE device_permissions (
    id          UUID PRIMARY KEY,
    device_id   UUID NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    permission  VARCHAR(32) NOT NULL,
    granted_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_device_permissions UNIQUE (device_id, user_id, permission)
);
CREATE INDEX idx_device_permissions_user ON device_permissions (user_id);

CREATE TABLE pairing_codes (
    id                UUID PRIMARY KEY,
    code              VARCHAR(16)  NOT NULL,
    poll_secret_hash  VARCHAR(64)  NOT NULL,
    public_key        VARCHAR(512) NOT NULL,
    fingerprint       VARCHAR(64)  NOT NULL,
    hostname          VARCHAR(255) NOT NULL,
    os_version        VARCHAR(255),
    manufacturer      VARCHAR(255),
    model             VARCHAR(255),
    agent_version     VARCHAR(64),
    status            VARCHAR(16)  NOT NULL,
    failed_attempts   INTEGER      NOT NULL DEFAULT 0,
    created_ip        VARCHAR(64),
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    confirmed_at      TIMESTAMP WITH TIME ZONE,
    confirmed_by      UUID REFERENCES users (id) ON DELETE CASCADE,
    device_id         UUID,
    CONSTRAINT uk_pairing_codes_code UNIQUE (code)
);
CREATE INDEX idx_pairing_codes_expires ON pairing_codes (expires_at);
CREATE INDEX idx_pairing_codes_created ON pairing_codes (created_at);

CREATE TABLE remote_sessions (
    id                 UUID PRIMARY KEY,
    user_id            UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    device_id          UUID NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    user_session_id    UUID,
    kind               VARCHAR(16) NOT NULL,
    connection_method  VARCHAR(16) NOT NULL,
    state              VARCHAR(16) NOT NULL,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    ended_at           TIMESTAMP WITH TIME ZONE,
    end_reason         VARCHAR(64)
);
CREATE INDEX idx_remote_sessions_user ON remote_sessions (user_id);
CREATE INDEX idx_remote_sessions_device ON remote_sessions (device_id);
CREATE INDEX idx_remote_sessions_state ON remote_sessions (state);

CREATE TABLE session_events (
    id          UUID PRIMARY KEY,
    session_id  UUID NOT NULL REFERENCES remote_sessions (id) ON DELETE CASCADE,
    event       VARCHAR(32) NOT NULL,
    actor       VARCHAR(16) NOT NULL,
    detail      VARCHAR(255),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_session_events_session ON session_events (session_id);

CREATE TABLE command_requests (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    device_id           UUID NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    executor_device_id  UUID NOT NULL,
    type                VARCHAR(32) NOT NULL,
    params              TEXT        NOT NULL,
    nonce               VARCHAR(64) NOT NULL,
    status              VARCHAR(16) NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at        TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_command_requests_nonce UNIQUE (user_id, nonce)
);
CREATE INDEX idx_command_requests_device ON command_requests (device_id);
CREATE INDEX idx_command_requests_executor ON command_requests (executor_device_id, status);
CREATE INDEX idx_command_requests_status_expires ON command_requests (status, expires_at);

CREATE TABLE command_results (
    id          UUID PRIMARY KEY,
    command_id  UUID NOT NULL REFERENCES command_requests (id) ON DELETE CASCADE,
    result      TEXT,
    error       VARCHAR(1024),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_command_results_command UNIQUE (command_id)
);

CREATE TABLE transfer_jobs (
    id                UUID PRIMARY KEY,
    user_id           UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    device_id         UUID NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    session_id        UUID REFERENCES remote_sessions (id) ON DELETE CASCADE,
    direction         VARCHAR(16)  NOT NULL,
    file_name         VARCHAR(255) NOT NULL,
    size_bytes        BIGINT       NOT NULL,
    transferred_bytes BIGINT       NOT NULL DEFAULT 0,
    sha256            VARCHAR(64),
    status            VARCHAR(16)  NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at      TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_transfer_jobs_user ON transfer_jobs (user_id);
CREATE INDEX idx_transfer_jobs_device ON transfer_jobs (device_id);

CREATE TABLE telemetry_snapshots (
    id                    UUID PRIMARY KEY,
    device_id             UUID NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    captured_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    cpu_usage_percent     DOUBLE PRECISION,
    cpu_temperature_c     DOUBLE PRECISION,
    memory_usage_percent  DOUBLE PRECISION,
    gpu_usage_percent     DOUBLE PRECISION,
    min_disk_free_percent DOUBLE PRECISION,
    data                  TEXT NOT NULL
);
CREATE INDEX idx_telemetry_device_time ON telemetry_snapshots (device_id, captured_at);
CREATE INDEX idx_telemetry_captured ON telemetry_snapshots (captured_at);

CREATE TABLE notification_preferences (
    user_id                          UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    enabled                          BOOLEAN NOT NULL DEFAULT TRUE,
    cat_connection                   BOOLEAN NOT NULL DEFAULT TRUE,
    cat_device_status                BOOLEAN NOT NULL DEFAULT TRUE,
    cat_hardware_alert               BOOLEAN NOT NULL DEFAULT TRUE,
    cat_transfer                     BOOLEAN NOT NULL DEFAULT TRUE,
    cat_update                       BOOLEAN NOT NULL DEFAULT TRUE,
    cpu_temp_threshold               INTEGER NOT NULL DEFAULT 90,
    storage_free_percent_threshold   INTEGER NOT NULL DEFAULT 10,
    cpu_usage_threshold              INTEGER NOT NULL DEFAULT 95,
    cooldown_minutes                 INTEGER NOT NULL DEFAULT 30,
    updated_at                       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE push_tokens (
    id            UUID PRIMARY KEY,
    user_id       UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token         VARCHAR(512) NOT NULL,
    platform      VARCHAR(16)  NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_push_tokens_token UNIQUE (token)
);
CREATE INDEX idx_push_tokens_user ON push_tokens (user_id);

CREATE TABLE gamepad_profiles (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name        VARCHAR(64) NOT NULL,
    layout      TEXT        NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_gamepad_profiles_name UNIQUE (user_id, name)
);

CREATE TABLE audit_logs (
    id          UUID PRIMARY KEY,
    user_id     UUID REFERENCES users (id) ON DELETE CASCADE,
    device_id   UUID,
    event       VARCHAR(64) NOT NULL,
    ip_address  VARCHAR(64),
    user_agent  VARCHAR(255),
    details     VARCHAR(2048),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_audit_logs_user ON audit_logs (user_id);
CREATE INDEX idx_audit_logs_created ON audit_logs (created_at);
CREATE INDEX idx_audit_logs_event ON audit_logs (event);
