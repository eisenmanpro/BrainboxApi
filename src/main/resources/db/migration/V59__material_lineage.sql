-- V59: expose material lineage as a queryable field instead of hiding it only
-- inside the block metadata JSON. Existing rows keep their metadata; new copies
-- fill this column in TeacherContentService.applyContent.
ALTER TABLE learning_content ADD COLUMN IF NOT EXISTS source_material_id VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_learning_content_source_material ON learning_content (source_material_id);
