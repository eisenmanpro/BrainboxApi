-- Reminder de-duplication for the no-class freeze job (plan §10).
ALTER TABLE teacher_assignment_state ADD COLUMN reminder_3d_sent_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE teacher_assignment_state ADD COLUMN reminder_1d_sent_at TIMESTAMP WITH TIME ZONE;
