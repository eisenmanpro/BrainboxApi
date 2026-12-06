-- Drafts carry the multi-block lesson payload and editor-only metadata.
ALTER TABLE content_drafts ADD COLUMN metadata TEXT;
