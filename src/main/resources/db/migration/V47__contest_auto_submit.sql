-- Deadline auto-submit: the server grades the answers a learner synced when the
-- contest window closes, so a lost connection at the final second is not data loss.
ALTER TABLE contest_submissions ADD COLUMN IF NOT EXISTS auto_submitted BOOLEAN NOT NULL DEFAULT FALSE;

-- The deadline sweep scans open sessions; keep that lookup bounded.
CREATE INDEX IF NOT EXISTS idx_contest_sessions_status ON contest_sessions (status);
