-- Multi-type review queue (2026-12-07). Generated units already carry
-- review_state; teacher-authored GLOBAL shares and GLOBAL exams need the same
-- durable state so the moderation queue can include them without a second table.
ALTER TABLE learning_posts ADD COLUMN IF NOT EXISTS review_state varchar(16) NOT NULL DEFAULT 'REVIEWED';
ALTER TABLE exams ADD COLUMN IF NOT EXISTS review_state varchar(16) NOT NULL DEFAULT 'REVIEWED';

CREATE INDEX IF NOT EXISTS ix_learning_posts_review_state
    ON learning_posts (review_state, visibility, created_at);
CREATE INDEX IF NOT EXISTS ix_exams_review_state
    ON exams (review_state, scope, created_at);
