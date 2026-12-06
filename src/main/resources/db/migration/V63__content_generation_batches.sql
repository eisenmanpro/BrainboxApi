-- V63: durable batch records so admins can answer who generated what, when,
-- with which task types and size, and how it was published.
CREATE TABLE content_generation_batches (
    id                uuid PRIMARY KEY,
    created_by        uuid REFERENCES users (id) ON DELETE SET NULL,
    schedule_id       uuid,
    source            varchar(16) NOT NULL DEFAULT 'BATCH',
    grade_level       varchar(32) NOT NULL,
    subject           varchar(128),
    task_types        text NOT NULL DEFAULT '[]',
    batch_size        integer NOT NULL DEFAULT 50,
    practice_papers   integer NOT NULL DEFAULT 1,
    language          varchar(8) NOT NULL DEFAULT 'en',
    standard_version  varchar(32) NOT NULL DEFAULT 'v1',
    status            varchar(16) NOT NULL DEFAULT 'RUNNING',
    summary_json      text,
    approved_by       uuid REFERENCES users (id) ON DELETE SET NULL,
    approved_at       timestamp with time zone,
    published_by      uuid REFERENCES users (id) ON DELETE SET NULL,
    published_at      timestamp with time zone,
    created_at        timestamp with time zone NOT NULL DEFAULT now(),
    updated_at        timestamp with time zone NOT NULL DEFAULT now(),
    version           bigint NOT NULL DEFAULT 0
);

ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS batch_id uuid REFERENCES content_generation_batches (id) ON DELETE SET NULL;
ALTER TABLE content_units ADD COLUMN IF NOT EXISTS batch_id uuid REFERENCES content_generation_batches (id) ON DELETE SET NULL;
CREATE INDEX ix_generation_jobs_batch ON generation_jobs (batch_id);
CREATE INDEX ix_content_units_batch ON content_units (batch_id);
CREATE INDEX ix_generation_batches_created ON content_generation_batches (created_at DESC, status);
