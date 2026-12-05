-- Paper-exam subject/component CBC strand mapping for weak-area analytics.
ALTER TABLE traditional_subject_configs
    ADD COLUMN IF NOT EXISTS cbc_strands TEXT;
ALTER TABLE traditional_exam_subjects
    ADD COLUMN IF NOT EXISTS cbc_strands TEXT;
