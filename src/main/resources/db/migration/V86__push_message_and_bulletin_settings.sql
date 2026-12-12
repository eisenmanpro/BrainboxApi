-- V86: per-category push switches the notification service actually reads.
--
-- The web notification screen already exposes "Parent messages" and "Staff
-- bulletin", and TeacherSettingsService persists them on teacher_settings, but
-- NotificationService decides push delivery from user_settings. Without these
-- columns the MESSAGE and ANNOUNCEMENT toggles were a placebo: the teacher
-- changed them and every message still pushed.
--
-- Separate statements keep the script portable to the H2 PostgreSQL-compat test
-- profile as well as real PostgreSQL.
ALTER TABLE user_settings ADD COLUMN IF NOT EXISTS push_messages boolean NOT NULL DEFAULT TRUE;
ALTER TABLE user_settings ADD COLUMN IF NOT EXISTS push_staff_bulletin boolean NOT NULL DEFAULT TRUE;
