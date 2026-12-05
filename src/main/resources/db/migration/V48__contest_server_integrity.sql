-- Server-derived contest integrity: record the answer revision observed on sync.
-- Client telemetry is no longer trusted for the score; only server-observed attempts
-- and answer changes contribute flags.
ALTER TABLE contest_sessions ADD COLUMN IF NOT EXISTS answer_hash varchar(64);
ALTER TABLE contest_sessions ADD COLUMN IF NOT EXISTS answer_revision integer NOT NULL DEFAULT 0;
ALTER TABLE contest_sessions ADD COLUMN IF NOT EXISTS last_synced_at timestamp with time zone;
