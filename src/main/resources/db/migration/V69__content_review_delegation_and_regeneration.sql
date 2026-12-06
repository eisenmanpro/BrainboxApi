-- Explicit non-global review delegation (2026-12-06). A platform admin can grant
-- a teacher review access to a named school's scoped content, optionally narrowed
-- by subject and grade, without moving the teacher into that school. School ICT
-- admins can grant the same only inside their own school.
CREATE TABLE IF NOT EXISTS content_review_delegations (
    id uuid PRIMARY KEY,
    delegate_user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    scope varchar(24) NOT NULL CHECK (scope IN ('GLOBAL', 'SCHOOL')),
    school_id uuid REFERENCES schools (id) ON DELETE CASCADE,
    subject varchar(64),
    grade_level varchar(32),
    granted_by uuid REFERENCES users (id) ON DELETE SET NULL,
    expires_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS ix_content_review_delegations_delegate
    ON content_review_delegations (delegate_user_id, scope, school_id);
CREATE INDEX IF NOT EXISTS ix_content_review_delegations_school
    ON content_review_delegations (school_id);

-- Regeneration replaces a blocked unit in place. The flag makes the worker
-- bypass the generation-key cache and revise the existing content instead of
-- returning it unchanged.
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS regenerate boolean NOT NULL DEFAULT false;
