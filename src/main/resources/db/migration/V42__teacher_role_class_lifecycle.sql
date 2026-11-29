-- Teacher role / class / subject lifecycle (docs/teacher_role_class_lifecycle_plan.md).
--
-- Ownership stays on teacher_classes.teacher_user_id; it becomes nullable so a
-- CTeacher demoted to NORMAL can release a class back to the unassigned pool
-- without inventing a placeholder teacher account.
ALTER TABLE teacher_classes ALTER COLUMN teacher_user_id DROP NOT NULL;

-- Classes a teacher teaches without owning them. One active row per teacher/class/subject;
-- a class+subject has exactly one teacher. Rows are deleted when the assignment is removed
-- (history lives in audit_logs / teacher_role_events).
CREATE TABLE IF NOT EXISTS teacher_class_subjects (
    id UUID PRIMARY KEY,
    school_id UUID NOT NULL REFERENCES schools (id),
    teacher_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    class_id UUID NOT NULL REFERENCES teacher_classes (id) ON DELETE CASCADE,
    subject_code VARCHAR(64) NOT NULL,
    assigned_by UUID REFERENCES users (id),
    source VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_tcs_source CHECK (source IN ('ICT_ADMIN', 'TEACHER'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_tcs_teacher_class_subject
    ON teacher_class_subjects (teacher_id, class_id, subject_code);
CREATE UNIQUE INDEX IF NOT EXISTS uq_tcs_class_subject
    ON teacher_class_subjects (class_id, subject_code);
CREATE INDEX IF NOT EXISTS ix_tcs_teacher
    ON teacher_class_subjects (teacher_id);
CREATE INDEX IF NOT EXISTS ix_tcs_class
    ON teacher_class_subjects (class_id);

-- Grace/freeze state for the "no class configured" rule. One row per teacher.
CREATE TABLE IF NOT EXISTS teacher_assignment_state (
    teacher_id UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    class_deadline_at TIMESTAMP WITH TIME ZONE,
    frozen_for_no_class BOOLEAN NOT NULL DEFAULT FALSE,
    frozen_at TIMESTAMP WITH TIME ZONE,
    frozen_reason VARCHAR(255),
    reactivation_count INTEGER NOT NULL DEFAULT 0,
    last_role_change_at TIMESTAMP WITH TIME ZONE,
    last_role_changed_by UUID REFERENCES users (id),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_teacher_assignment_deadline
    ON teacher_assignment_state (class_deadline_at);

-- Structured role-change history (audit_logs stays the human-facing feed).
CREATE TABLE IF NOT EXISTS teacher_role_events (
    id UUID PRIMARY KEY,
    school_id UUID NOT NULL REFERENCES schools (id),
    teacher_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    actor_id UUID REFERENCES users (id),
    from_role VARCHAR(32) NOT NULL,
    to_role VARCHAR(32) NOT NULL,
    from_owned_class UUID REFERENCES teacher_classes (id),
    to_owned_class UUID REFERENCES teacher_classes (id),
    coordinator_grade VARCHAR(32),
    reason VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS ix_teacher_role_events_teacher
    ON teacher_role_events (teacher_id, created_at);
CREATE INDEX IF NOT EXISTS ix_teacher_role_events_school
    ON teacher_role_events (school_id, created_at);
