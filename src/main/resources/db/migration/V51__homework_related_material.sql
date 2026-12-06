-- A homework can carry one reading/context learning material. The material id is
-- the learning_content block id; access is granted to the assigned class/learners.
ALTER TABLE homework ADD COLUMN related_material_id VARCHAR(64);
CREATE INDEX idx_homework_related_material ON homework (related_material_id);
