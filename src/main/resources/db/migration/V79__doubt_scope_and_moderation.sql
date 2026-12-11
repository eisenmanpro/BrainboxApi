-- V79: doubt forum scope, filters and teacher moderation.
--
-- The forum is a cross-school public space for authenticated users (owner
-- decision), so school/grade are filter dimensions, not read restrictions.
-- They are snapshotted at ask time so a learner transfer does not rewrite
-- history. Freeze is the teacher moderation axis beside lifecycle status; a
-- frozen question is retained for 3 days and then hard-deleted by the
-- scheduler. Moderation events deliberately have no FK to the question so the
-- audit trail survives that deletion.

ALTER TABLE doubt_questions ADD COLUMN school_id uuid;
ALTER TABLE doubt_questions ADD COLUMN grade_level varchar(32);
ALTER TABLE doubt_questions ADD COLUMN frozen boolean NOT NULL DEFAULT FALSE;
ALTER TABLE doubt_questions ADD COLUMN frozen_reason text;
ALTER TABLE doubt_questions ADD COLUMN frozen_at timestamp with time zone;
ALTER TABLE doubt_questions ADD COLUMN frozen_by uuid;
ALTER TABLE doubt_questions ADD COLUMN client_question_id varchar(64);

ALTER TABLE doubt_questions
    ADD CONSTRAINT fk_doubt_questions_school
    FOREIGN KEY (school_id) REFERENCES schools (id) ON DELETE SET NULL;
ALTER TABLE doubt_questions
    ADD CONSTRAINT fk_doubt_questions_frozen_by
    FOREIGN KEY (frozen_by) REFERENCES users (id) ON DELETE SET NULL;

CREATE INDEX ix_doubt_questions_school_grade ON doubt_questions (school_id, grade_level);
CREATE INDEX ix_doubt_questions_frozen ON doubt_questions (frozen, frozen_at);

-- Idempotent ask: a replay after a lost response returns the original row.
-- Nulls stay distinct in both PostgreSQL and H2, so legacy rows are unaffected.
CREATE UNIQUE INDEX uq_doubt_question_client ON doubt_questions (author_id, client_question_id);

CREATE TABLE doubt_moderation_events (
    id                  uuid PRIMARY KEY,
    question_id         uuid NOT NULL,
    question_title      varchar(255),
    moderator_id        uuid REFERENCES users (id) ON DELETE SET NULL,
    moderator_school_id uuid REFERENCES schools (id) ON DELETE SET NULL,
    action              varchar(24) NOT NULL,
    reason              text,
    created_at          timestamp with time zone NOT NULL DEFAULT now(),
    updated_at          timestamp with time zone NOT NULL DEFAULT now(),
    version             bigint NOT NULL DEFAULT 0
);

CREATE INDEX ix_doubt_moderation_question ON doubt_moderation_events (question_id, created_at);

-- Existing rows get the author's school/grade so the filters work immediately.
UPDATE doubt_questions
SET school_id = (SELECT u.school_id FROM users u WHERE u.id = doubt_questions.author_id),
    grade_level = (SELECT u.grade_level FROM users u WHERE u.id = doubt_questions.author_id)
WHERE school_id IS NULL OR grade_level IS NULL;
