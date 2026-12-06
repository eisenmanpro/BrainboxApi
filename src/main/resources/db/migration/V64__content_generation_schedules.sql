-- V64: when public content should be generated. One-off or recurring schedules
-- record the actor, task types, size and review/publish policy.
CREATE TABLE content_generation_schedules (
    id                uuid PRIMARY KEY,
    name              varchar(160) NOT NULL,
    enabled           boolean NOT NULL DEFAULT true,
    run_at            timestamp with time zone,
    cron              varchar(120),
    time_zone         varchar(64) NOT NULL DEFAULT 'UTC',
    grade_levels      text NOT NULL DEFAULT '[]',
    subjects          text,
    task_types        text NOT NULL DEFAULT '[]',
    batch_size        integer NOT NULL DEFAULT 50,
    practice_papers   integer NOT NULL DEFAULT 1,
    language          varchar(8) NOT NULL DEFAULT 'en',
    standard_version  varchar(32) NOT NULL DEFAULT 'v1',
    scope             varchar(24) NOT NULL DEFAULT 'GLOBAL',
    review_policy_id  uuid,
    publish_authority varchar(16) NOT NULL DEFAULT 'AUTO',
    created_by        uuid REFERENCES users (id) ON DELETE SET NULL,
    updated_by        uuid REFERENCES users (id) ON DELETE SET NULL,
    last_run_at       timestamp with time zone,
    next_run_at       timestamp with time zone,
    last_batch_id     uuid REFERENCES content_generation_batches (id) ON DELETE SET NULL,
    last_summary_json text,
    created_at        timestamp with time zone NOT NULL DEFAULT now(),
    updated_at        timestamp with time zone NOT NULL DEFAULT now(),
    version           bigint NOT NULL DEFAULT 0
);

CREATE INDEX ix_content_generation_schedules_due ON content_generation_schedules (enabled, next_run_at);
