-- V66: make "who published this" queryable on the moderation outcome rather
-- than inferring it from reviewer_id + auto_approved.
ALTER TABLE moderation_outcomes ADD COLUMN IF NOT EXISTS published_by uuid REFERENCES users (id) ON DELETE SET NULL;
ALTER TABLE moderation_outcomes ADD COLUMN IF NOT EXISTS publish_mode varchar(16);
