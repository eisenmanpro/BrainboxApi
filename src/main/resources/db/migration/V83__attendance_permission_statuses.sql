-- V83: explicit "with permission" attendance statuses.
--
-- The old model collapsed every justified absence into EXCUSED, which made the
-- register and the printed sheet unable to tell an authorised absence (AP) from
-- an authorised late arrival (LP). This migration widens the status column,
-- rewrites every existing EXCUSED row to ABSENT_WITH_PERMISSION, and admits the
-- new values. EXCUSED stays in the constraint only so a stale offline client can
-- still sync (the service normalises it); new rows never use it.
ALTER TABLE attendance_records ALTER COLUMN status TYPE varchar(32);

ALTER TABLE attendance_records DROP CONSTRAINT IF EXISTS ck_attendance_status;

UPDATE attendance_records SET status = 'ABSENT_WITH_PERMISSION' WHERE status = 'EXCUSED';

ALTER TABLE attendance_records ADD CONSTRAINT ck_attendance_status
    CHECK (status IN ('PRESENT', 'ABSENT', 'LATE', 'ABSENT_WITH_PERMISSION', 'LATE_WITH_PERMISSION', 'EXCUSED'));
