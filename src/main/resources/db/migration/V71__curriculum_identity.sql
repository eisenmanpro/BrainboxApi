-- V71: one subject identity for every curriculum surface.
--
-- The subject catalogue existed from V9 but was only read by Profile. The rest
-- of the platform matched cbc_strands.subject to a subject *name* with alias
-- maps, which merged distinct senior-school subjects (Physics -> Integrated
-- Science, History -> Social Studies) and could not carry a paper-report
-- abbreviation. This migration adds the missing identity fields without
-- deleting legacy rows, so historical analytics keep resolving.
--
-- Additive and idempotent: existing installs upgrade in place.

-- ---------------------------------------------------------------------------
-- 1. Subject abbreviations (3 characters, globally unique)
-- ---------------------------------------------------------------------------
ALTER TABLE subjects ADD COLUMN IF NOT EXISTS abbreviation varchar(3);

UPDATE subjects
SET abbreviation = CASE code
    WHEN 'ENG'     THEN 'ENG'
    WHEN 'KIS'     THEN 'KIS'
    WHEN 'MAT'     THEN 'MAT'
    WHEN 'ENV'     THEN 'ENV'
    WHEN 'HYG'     THEN 'HYG'
    WHEN 'RE'      THEN 'REL'
    WHEN 'CAT'     THEN 'CRA'
    WHEN 'PHE'     THEN 'PHE'
    WHEN 'SCI'     THEN 'SCI'
    WHEN 'SST'     THEN 'SST'
    WHEN 'HSC'     THEN 'HSC'
    WHEN 'AGR'     THEN 'AGR'
    WHEN 'INTS'    THEN 'INT'
    WHEN 'BUS'     THEN 'BUS'
    WHEN 'PRETECH' THEN 'PRT'
    WHEN 'CAS'     THEN 'CAS'
    ELSE abbreviation
END
WHERE abbreviation IS NULL;

-- Subjects introduced by V57 strand rows were never added to the catalogue.
-- They are separate senior-school learning areas, not aliases.
INSERT INTO subjects (id, code, name, grade_bands, sort_order, abbreviation) VALUES
    ('33333333-3333-4333-8333-000000000017', 'PHY', 'Physics',            '["10-12"]', 17, 'PHY'),
    ('33333333-3333-4333-8333-000000000018', 'CHE', 'Chemistry',          '["10-12"]', 18, 'CHE'),
    ('33333333-3333-4333-8333-000000000019', 'BIO', 'Biology',            '["10-12"]', 19, 'BIO'),
    ('33333333-3333-4333-8333-000000000020', 'HIS', 'History',            '["10-12"]', 20, 'HIS'),
    ('33333333-3333-4333-8333-000000000021', 'GEO', 'Geography',          '["10-12"]', 21, 'GEO'),
    ('33333333-3333-4333-8333-000000000022', 'CSC', 'Computer Science',   '["10-12"]', 22, 'CSC'),
    ('33333333-3333-4333-8333-000000000023', 'HED', 'Health Education',   '["10-12"]', 23, 'HED');

-- Any row that still has no abbreviation (a future insert) keeps a deterministic
-- value instead of failing a NOT NULL migration.
UPDATE subjects
SET abbreviation = upper(substr(code, 1, 3))
WHERE abbreviation IS NULL;

ALTER TABLE subjects ALTER COLUMN abbreviation SET NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_subject_abbreviation ON subjects (abbreviation);
CREATE INDEX IF NOT EXISTS ix_subjects_abbreviation_active ON subjects (abbreviation, is_active);

-- ---------------------------------------------------------------------------
-- 2. Strand -> subject identity
-- ---------------------------------------------------------------------------
ALTER TABLE cbc_strands ADD COLUMN IF NOT EXISTS subject_code varchar(32);
ALTER TABLE cbc_strands ADD COLUMN IF NOT EXISTS is_active boolean NOT NULL DEFAULT TRUE;

-- Exact catalogue-name match first.
UPDATE cbc_strands s
SET subject_code = subj.code
FROM subjects subj
WHERE s.subject_code IS NULL
  AND lower(btrim(s.subject)) = lower(btrim(subj.name));

-- Legacy spellings that were used by the old hardcoded lists. These are
-- compatibility aliases for *old rows only*; new lookups use subject_code.
UPDATE cbc_strands SET subject_code = 'SCI'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('science', 'science & technology', 'science and technology');

UPDATE cbc_strands SET subject_code = 'INT'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('integrated science', 'intsci');

UPDATE cbc_strands SET subject_code = 'CRA'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('creative arts', 'creative arts & craft', 'creative arts and craft');

UPDATE cbc_strands SET subject_code = 'PHE'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('physical & health education', 'physical and health education', 'phe');

UPDATE cbc_strands SET subject_code = 'SST'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('social studies', 'social study', 'sst');

UPDATE cbc_strands SET subject_code = 'REL'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('religious education', 're');

UPDATE cbc_strands SET subject_code = 'PRT'
WHERE subject_code IS NULL
  AND lower(btrim(subject)) IN ('pre-technical studies', 'pre technical studies', 'pretech');

CREATE INDEX IF NOT EXISTS ix_cbc_strands_subject_code
    ON cbc_strands (subject_code, is_active, level, grade_level, sort_order);
CREATE INDEX IF NOT EXISTS ix_cbc_strands_active_code
    ON cbc_strands (is_active, code);

-- ---------------------------------------------------------------------------
-- 3. Material identity on content rows (code is allocated in application code;
--    this column only stores it). Existing rows stay NULL until their next save.
-- ---------------------------------------------------------------------------
ALTER TABLE learning_posts ADD COLUMN IF NOT EXISTS code varchar(64);
ALTER TABLE readable_files ADD COLUMN IF NOT EXISTS code varchar(64);
CREATE UNIQUE INDEX IF NOT EXISTS uq_learning_posts_code ON learning_posts (code);
CREATE UNIQUE INDEX IF NOT EXISTS uq_readable_files_code ON readable_files (code);
