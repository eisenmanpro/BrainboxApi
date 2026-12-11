-- Teacher generation history dismissal. The durable job row is kept for audit,
-- but a dismissed job no longer appears in the teacher's recent-generation list.
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS dismissed_at timestamp with time zone;

CREATE INDEX IF NOT EXISTS idx_generation_jobs_requested_by_dismissed
    ON generation_jobs (requested_by, dismissed_at);
