-- Design artifact only. Not installed or executed by the application scaffold.
-- Connection-level WAL / busy_timeout configuration belongs to runtime setup.
PRAGMA foreign_keys = ON;

CREATE TABLE platforms (
    id TEXT PRIMARY KEY,
    display_name TEXT NOT NULL,
    adapter_version TEXT,
    availability TEXT NOT NULL DEFAULT 'NOT_IMPLEMENTED'
        CHECK (availability IN ('NOT_IMPLEMENTED', 'AVAILABLE')),
    enabled INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
    record_url TEXT NOT NULL,
    interval_seconds INTEGER NOT NULL DEFAULT 3600 CHECK (interval_seconds >= 60),
    auth_state TEXT NOT NULL DEFAULT 'UNKNOWN' CHECK (auth_state IN ('UNKNOWN', 'VALID', 'LOGIN_REQUIRED')),
    check_health TEXT NOT NULL DEFAULT 'NEVER' CHECK (check_health IN ('NEVER', 'OK', 'PARTIAL', 'ERROR')),
    initial_sync_completed INTEGER NOT NULL DEFAULT 0 CHECK (initial_sync_completed IN (0, 1)),
    next_check_at INTEGER,
    last_attempt_at INTEGER,
    last_success_at INTEGER,
    last_error_code TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE TABLE check_runs (
    id TEXT PRIMARY KEY,
    platform_id TEXT NOT NULL REFERENCES platforms(id),
    trigger TEXT NOT NULL CHECK (trigger IN ('SCHEDULED', 'MANUAL', 'LOGIN_RECOVERED', 'RETRY')),
    status TEXT NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'PARTIAL', 'LOGIN_REQUIRED', 'FAILED', 'INTERRUPTED')),
    attempt INTEGER NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    created_at INTEGER NOT NULL,
    started_at INTEGER,
    finished_at INTEGER,
    observed_count INTEGER NOT NULL DEFAULT 0 CHECK (observed_count >= 0),
    changed_count INTEGER NOT NULL DEFAULT 0 CHECK (changed_count >= 0),
    error_code TEXT,
    safe_error_message TEXT
);
CREATE UNIQUE INDEX uq_check_runs_active ON check_runs(platform_id) WHERE status IN ('QUEUED', 'RUNNING');
CREATE INDEX ix_check_runs_history ON check_runs(platform_id, created_at DESC);

CREATE TABLE applications (
    id TEXT PRIMARY KEY,
    platform_id TEXT NOT NULL REFERENCES platforms(id),
    source_application_id TEXT NOT NULL,
    company TEXT,
    position TEXT,
    recruitment_batch TEXT,
    detail_url TEXT,
    raw_status TEXT NOT NULL,
    recruitment_status TEXT NOT NULL CHECK (recruitment_status IN ('IN_PROGRESS', 'OFFERED', 'FAILED', 'WITHDRAWN', 'CANCELLED', 'ENDED', 'UNKNOWN')),
    stage TEXT NOT NULL CHECK (stage IN ('SCREENING', 'ASSESSMENT', 'INTERVIEW', 'OFFER', 'OTHER', 'UNKNOWN')),
    round TEXT,
    monitor_eligible INTEGER NOT NULL DEFAULT 1 CHECK (monitor_eligible IN (0, 1)),
    monitoring_status TEXT NOT NULL CHECK (monitoring_status IN ('MONITORING', 'STOPPED')),
    stop_reason TEXT,
    verification_state TEXT NOT NULL DEFAULT 'CURRENT' CHECK (verification_state IN ('CURRENT', 'MISSING', 'UNMAPPED')),
    version INTEGER NOT NULL CHECK (version >= 1),
    fingerprint TEXT NOT NULL,
    current_snapshot_json TEXT NOT NULL CHECK (json_valid(current_snapshot_json)),
    first_seen_at INTEGER NOT NULL,
    last_observed_at INTEGER NOT NULL,
    last_changed_at INTEGER,
    ended_at INTEGER,
    UNIQUE (platform_id, source_application_id),
    CHECK ((monitoring_status = 'MONITORING' AND ended_at IS NULL AND stop_reason IS NULL)
        OR (monitoring_status = 'STOPPED' AND ended_at IS NOT NULL AND stop_reason IS NOT NULL))
);
CREATE INDEX ix_applications_monitoring ON applications(monitoring_status, last_changed_at DESC, id);

CREATE TABLE application_observations (
    id TEXT PRIMARY KEY,
    application_id TEXT NOT NULL REFERENCES applications(id),
    check_run_id TEXT NOT NULL REFERENCES check_runs(id),
    application_version INTEGER NOT NULL CHECK (application_version >= 1),
    fingerprint TEXT NOT NULL,
    snapshot_json TEXT NOT NULL CHECK (json_valid(snapshot_json)),
    observed_at INTEGER NOT NULL,
    source_updated_at INTEGER,
    UNIQUE (application_id, application_version)
);

CREATE TABLE change_events (
    id TEXT PRIMARY KEY,
    platform_id TEXT NOT NULL REFERENCES platforms(id),
    application_id TEXT REFERENCES applications(id),
    check_run_id TEXT REFERENCES check_runs(id),
    application_version INTEGER,
    type TEXT NOT NULL CHECK (type IN ('PROGRESS_CHANGED', 'APPLICATION_FAILED', 'OFFER_CHANGED', 'APPLICATION_ENDED', 'NEW_APPLICATION', 'PLATFORM_ATTENTION')),
    before_json TEXT CHECK (before_json IS NULL OR json_valid(before_json)),
    after_json TEXT CHECK (after_json IS NULL OR json_valid(after_json)),
    changed_fields_json TEXT NOT NULL CHECK (json_valid(changed_fields_json)),
    title TEXT NOT NULL,
    summary TEXT NOT NULL,
    occurred_at INTEGER NOT NULL,
    source_updated_at INTEGER,
    read_at INTEGER,
    dedup_key TEXT NOT NULL UNIQUE
);
CREATE INDEX ix_events_unread ON change_events(read_at, occurred_at DESC, id);
CREATE INDEX ix_events_application ON change_events(application_id, occurred_at DESC, id);

CREATE TABLE notification_deliveries (
    id TEXT PRIMARY KEY,
    event_id TEXT NOT NULL REFERENCES change_events(id),
    channel TEXT NOT NULL CHECK (channel IN ('MACOS')),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'RETRY', 'FAILED', 'DISABLED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at INTEGER NOT NULL,
    lease_until INTEGER,
    last_error_code TEXT,
    sent_at INTEGER,
    created_at INTEGER NOT NULL,
    UNIQUE (event_id, channel)
);
CREATE INDEX ix_deliveries_due ON notification_deliveries(status, next_attempt_at);

CREATE TABLE login_sessions (
    id TEXT PRIMARY KEY,
    platform_id TEXT NOT NULL REFERENCES platforms(id),
    status TEXT NOT NULL CHECK (status IN ('OPENING', 'WAITING_USER', 'VERIFYING', 'SUCCEEDED', 'CANCELLED', 'EXPIRED', 'FAILED')),
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    finished_at INTEGER,
    safe_message TEXT
);
CREATE UNIQUE INDEX uq_login_sessions_active ON login_sessions(platform_id) WHERE status IN ('OPENING', 'WAITING_USER', 'VERIFYING');

CREATE TABLE schema_migrations (
    version INTEGER PRIMARY KEY,
    checksum TEXT NOT NULL,
    applied_at INTEGER NOT NULL
);
