-- Driving School Telemetry — server schema (PostgreSQL 13+). Idempotent: safe to run on every start.
CREATE TABLE IF NOT EXISTS schools (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    school_id TEXT NOT NULL REFERENCES schools(id),
    role TEXT NOT NULL CHECK (role IN ('ADMIN', 'INSTRUCTOR', 'STUDENT')),
    login TEXT NOT NULL,
    display_name TEXT NOT NULL,
    -- NULL = account synced from a device, cannot log in to the server until an admin sets a password.
    password_hash TEXT,
    instructor_id TEXT,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at_ms BIGINT NOT NULL,
    UNIQUE (login)
);

CREATE TABLE IF NOT EXISTS cars (
    id TEXT PRIMARY KEY,
    school_id TEXT NOT NULL REFERENCES schools(id),
    plate TEXT NOT NULL,
    model TEXT NOT NULL,
    transmission TEXT NOT NULL,
    updated_at_ms BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS lessons (
    id TEXT PRIMARY KEY,
    school_id TEXT NOT NULL REFERENCES schools(id),
    student_id TEXT NOT NULL,
    instructor_id TEXT NOT NULL,
    car_id TEXT,
    start_ms BIGINT NOT NULL,
    end_ms BIGINT,
    is_demo BOOLEAN NOT NULL DEFAULT FALSE,
    overall_score INT,
    instructor_grade INT,
    instructor_comment TEXT,
    report JSONB,
    reviews JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at_ms BIGINT NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS lessons_student ON lessons (student_id, start_ms);
CREATE INDEX IF NOT EXISTS lessons_school_updated ON lessons (school_id, updated_at_ms);

-- One row per fused sample (5 Hz). PK makes re-sent batches idempotent.
CREATE TABLE IF NOT EXISTS samples (
    lesson_id TEXT NOT NULL,
    t_ms BIGINT NOT NULL,
    lat DOUBLE PRECISION,
    lon DOUBLE PRECISION,
    gps_accuracy_m REAL,
    speed_mps REAL,
    speed_source TEXT NOT NULL,
    long_acc REAL,
    accel_source TEXT NOT NULL,
    lat_acc REAL,
    yaw_rate REAL,
    rpm INT,
    throttle_pct REAL,
    coolant_c INT,
    speed_limit_kmh INT,
    PRIMARY KEY (lesson_id, t_ms)
);

CREATE TABLE IF NOT EXISTS audit_log (
    id BIGSERIAL PRIMARY KEY,
    at TIMESTAMPTZ NOT NULL DEFAULT now(),
    user_id TEXT,
    action TEXT NOT NULL,
    details TEXT
);

-- Server-side change numbers for pull sync (migration, idempotent). Pull cursors compare these, never device clocks.
-- Existing rows get a number when the column is added, and every upsert that changes a row assigns a new one.
CREATE SEQUENCE IF NOT EXISTS change_seq;
ALTER TABLE users ADD COLUMN IF NOT EXISTS rev BIGINT NOT NULL DEFAULT nextval('change_seq');
ALTER TABLE cars ADD COLUMN IF NOT EXISTS rev BIGINT NOT NULL DEFAULT nextval('change_seq');
ALTER TABLE lessons ADD COLUMN IF NOT EXISTS rev BIGINT NOT NULL DEFAULT nextval('change_seq');
CREATE INDEX IF NOT EXISTS users_school_rev ON users (school_id, rev);
CREATE INDEX IF NOT EXISTS cars_school_rev ON cars (school_id, rev);
CREATE INDEX IF NOT EXISTS lessons_school_rev ON lessons (school_id, rev);
