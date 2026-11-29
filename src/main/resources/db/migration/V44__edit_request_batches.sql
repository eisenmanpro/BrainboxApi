-- Batch edit requests let a class teacher select several learners in one action.
-- Existing single-subject requests keep a null batch_id and remain valid.
ALTER TABLE traditional_edit_requests ADD COLUMN batch_id UUID;
CREATE INDEX ix_traditional_edit_requests_batch ON traditional_edit_requests (batch_id);
