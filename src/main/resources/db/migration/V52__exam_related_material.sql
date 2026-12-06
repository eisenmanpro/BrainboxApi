-- An exam can carry one reading/context learning material; assignment access uses
-- the exam's school/class targeting.
ALTER TABLE exams ADD COLUMN related_material_id VARCHAR(64);
CREATE INDEX idx_exams_related_material ON exams (related_material_id);
