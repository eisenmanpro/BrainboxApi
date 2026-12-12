-- V82: server-synced homework drafts.
--
-- The homework table requires a complete, publishable row (title, class, due
-- date, ...). A composer draft is incomplete by definition, so it lives here as
-- opaque JSON until the teacher publishes it into a real homework row.
CREATE TABLE homework_drafts (
    id          varchar(128) PRIMARY KEY,
    teacher_id  uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    school_id   uuid REFERENCES schools (id) ON DELETE SET NULL,
    payload     text NOT NULL,
    created_at  timestamp with time zone NOT NULL DEFAULT now(),
    updated_at  timestamp with time zone NOT NULL DEFAULT now()
);

CREATE INDEX ix_homework_drafts_teacher ON homework_drafts (teacher_id, updated_at DESC);
