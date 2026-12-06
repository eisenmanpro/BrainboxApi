-- Material-library visibility.
--
-- scope remains for Android/legacy compatibility, while visibility is the explicit
-- library audience. Existing GLOBAL content stays public, school content stays
-- school-visible, and the old school+grade+teacher value becomes private: class and
-- learner distribution now happens through assignments.
ALTER TABLE learning_posts ADD COLUMN visibility VARCHAR(24);
UPDATE learning_posts
SET visibility = CASE
    WHEN scope = 'GLOBAL' THEN 'GLOBAL'
    WHEN scope = 'SCHOOL' THEN 'SCHOOL'
    WHEN teacher_id IS NULL THEN 'GRADE'
    ELSE 'PRIVATE'
END;
ALTER TABLE learning_posts ALTER COLUMN visibility SET NOT NULL;
ALTER TABLE learning_posts ALTER COLUMN visibility SET DEFAULT 'PRIVATE';

ALTER TABLE readable_files ADD COLUMN visibility VARCHAR(24);
UPDATE readable_files
SET visibility = CASE
    WHEN scope = 'GLOBAL' THEN 'GLOBAL'
    WHEN scope = 'SCHOOL' THEN 'SCHOOL'
    ELSE 'GRADE'
END;
ALTER TABLE readable_files ALTER COLUMN visibility SET NOT NULL;
ALTER TABLE readable_files ALTER COLUMN visibility SET DEFAULT 'PRIVATE';

CREATE INDEX idx_learning_posts_visibility ON learning_posts (visibility, status);
CREATE INDEX idx_readable_files_visibility ON readable_files (visibility, is_active);
