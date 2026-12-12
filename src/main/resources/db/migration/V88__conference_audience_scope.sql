-- Conference audience scoping and the learner/guardian self-booking path.
-- A slot can now name a grade, a class and/or individual recipients. The old
-- six coarse audience targets stay valid for compatibility; new targets add
-- teacher/parent/learner/class scopes.

ALTER TABLE conference_slots ADD COLUMN IF NOT EXISTS audience_grade_level VARCHAR(32);
ALTER TABLE conference_slots ADD COLUMN IF NOT EXISTS audience_class_id UUID;
-- Comma-separated user UUIDs for INDIVIDUAL/TEACHERS/PARENTS/LEARNERS scopes.
ALTER TABLE conference_slots ADD COLUMN IF NOT EXISTS audience_user_ids TEXT;

CREATE INDEX IF NOT EXISTS ix_conference_slots_audience_grade
    ON conference_slots (audience_grade_level);
CREATE INDEX IF NOT EXISTS ix_conference_slots_audience_class
    ON conference_slots (audience_class_id);
