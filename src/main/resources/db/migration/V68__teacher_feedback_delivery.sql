-- Feedback delivery/read state and source context. Existing rows are treated as
-- already delivered because they were stored before this column existed.
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS delivery_state varchar(16) NOT NULL DEFAULT 'DELIVERED';
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS delivered_at timestamp with time zone;
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS read_at timestamp with time zone;
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS acknowledged_at timestamp with time zone;
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS acknowledgement_note text;
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS source_kind varchar(24);
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS source_id varchar(120);
ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS template_id varchar(80);

UPDATE teacher_feedback SET delivered_at = created_at WHERE delivered_at IS NULL;

CREATE INDEX IF NOT EXISTS ix_teacher_feedback_student_state
    ON teacher_feedback (student_id, delivery_state, created_at);
