-- Live-class access hardening (Visibility + roster lookups).
--
-- Visibility is now enforced on every read, on the signaling handshake and on
-- teacher writes. These indexes keep the filtered list/detail and the class
-- membership checks cheap as live_classes grows. No column is added: visibility,
-- the school-class link and the chat/settings flags already exist on the table.
CREATE INDEX IF NOT EXISTS ix_live_classes_school_visibility_status
    ON live_classes (school_id, visibility, status, scheduled_start);

CREATE INDEX IF NOT EXISTS ix_live_classes_teacher_status_start
    ON live_classes (teacher_id, status, scheduled_start);

-- Participant presence is read by class ordered by join time for the roster.
CREATE INDEX IF NOT EXISTS ix_live_participants_class_join
    ON live_class_participants (class_id, join_time);

-- Chat transcripts are read by class ordered by sent_at and the idempotency key is
-- already unique; live_polls already has (class_id, created_at). No further index.
