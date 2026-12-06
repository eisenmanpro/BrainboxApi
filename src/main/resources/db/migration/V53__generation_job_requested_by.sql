-- Interactive generation jobs belong to the teacher who submitted them so the
-- workspace can list and adopt their results. Batch/proactive rows stay null.
ALTER TABLE generation_jobs ADD COLUMN requested_by UUID;
CREATE INDEX idx_generation_jobs_requested_by ON generation_jobs (requested_by, created_at);
