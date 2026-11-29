-- Explicit lifecycle override audit. Advancing PRE_FINAL despite an outstanding
-- class register is allowed only through the guarded override path and must leave
-- a durable record of who did it, why, and which classes were outstanding.
ALTER TABLE traditional_exams ADD COLUMN override_by UUID;
ALTER TABLE traditional_exams ADD COLUMN override_reason TEXT;
ALTER TABLE traditional_exams ADD COLUMN override_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE traditional_exams ADD COLUMN override_outstanding_class_tags TEXT;
