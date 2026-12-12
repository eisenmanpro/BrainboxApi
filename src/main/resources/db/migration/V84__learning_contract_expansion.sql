-- V84: learning-contract expansion.
--
-- Contracts gain a readable title, an owning class/grade, a focus area
-- (subject + optional CBC strand), a review cadence and notes. Focus areas are a
-- child table rather than JSON so the list can filter by subject/strand with an
-- index. The template catalogue carries the same focus metadata so a template
-- can prefill the create wizard. Teacher feedback gains a CBC strand tag so
-- tagged feedback can join the evidence rollup.

ALTER TABLE learning_contracts ADD COLUMN IF NOT EXISTS title VARCHAR(200) NOT NULL DEFAULT '';
ALTER TABLE learning_contracts ADD COLUMN IF NOT EXISTS class_id UUID REFERENCES teacher_classes (id) ON DELETE SET NULL;
ALTER TABLE learning_contracts ADD COLUMN IF NOT EXISTS grade_level VARCHAR(64);
ALTER TABLE learning_contracts ADD COLUMN IF NOT EXISTS review_cadence VARCHAR(16) NOT NULL DEFAULT 'WEEKLY';
ALTER TABLE learning_contracts ADD COLUMN IF NOT EXISTS notes TEXT;

CREATE INDEX IF NOT EXISTS ix_learning_contracts_class ON learning_contracts (class_id);
CREATE INDEX IF NOT EXISTS ix_learning_contracts_teacher_updated ON learning_contracts (teacher_id, last_updated DESC);
CREATE INDEX IF NOT EXISTS ix_learning_contracts_grade ON learning_contracts (grade_level);

CREATE TABLE IF NOT EXISTS learning_contract_focus_areas (
    id            uuid PRIMARY KEY,
    contract_id   uuid NOT NULL REFERENCES learning_contracts (id) ON DELETE CASCADE,
    subject_code  varchar(32) NOT NULL,
    subject_name  varchar(128) NOT NULL,
    strand_code   varchar(64),
    strand_name   varchar(160),
    sort_order    integer NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS ix_contract_focus_contract ON learning_contract_focus_areas (contract_id, sort_order);
CREATE INDEX IF NOT EXISTS ix_contract_focus_subject ON learning_contract_focus_areas (subject_code);
CREATE INDEX IF NOT EXISTS ix_contract_focus_strand ON learning_contract_focus_areas (strand_code);

ALTER TABLE contract_templates ADD COLUMN IF NOT EXISTS subject_code VARCHAR(32);
ALTER TABLE contract_templates ADD COLUMN IF NOT EXISTS subject_name VARCHAR(128);
ALTER TABLE contract_templates ADD COLUMN IF NOT EXISTS strand_code VARCHAR(64);
ALTER TABLE contract_templates ADD COLUMN IF NOT EXISTS strand_name VARCHAR(160);
ALTER TABLE contract_templates ADD COLUMN IF NOT EXISTS default_review_cadence VARCHAR(16) NOT NULL DEFAULT 'WEEKLY';

ALTER TABLE teacher_feedback ADD COLUMN IF NOT EXISTS cbc_strand_tag VARCHAR(128);
CREATE INDEX IF NOT EXISTS ix_feedback_cbc_strand ON teacher_feedback (cbc_strand_tag);

-- Existing built-in templates: attach a useful focus and cadence.
UPDATE contract_templates
SET subject_code = 'MAT', subject_name = 'Mathematics', strand_code = 'MAT-NUM',
    strand_name = 'Numbers', default_review_cadence = 'WEEKLY'
WHERE id = '11111111-1111-4111-8111-111111111101';

UPDATE contract_templates
SET default_review_cadence = 'WEEKLY'
WHERE id = '11111111-1111-4111-8111-111111111102';

UPDATE contract_templates
SET default_review_cadence = 'FORTNIGHTLY'
WHERE id = '11111111-1111-4111-8111-111111111103';

-- Subject/strand-specific templates. Fixed ids keep re-runs idempotent.
INSERT INTO contract_templates (
    id, title, description, category, default_commitments,
    subject_code, subject_name, strand_code, strand_name, default_review_cadence
) VALUES
('11111111-1111-4111-8111-111111111104',
 'Reading Fluency Plan',
 'Build fluent reading and comprehension with a short daily read and a weekly check-in.',
 'LITERACY',
 '[{"id":"c1","party":"STUDENT","text":"Read aloud for 15 minutes every day and record the pages"},{"id":"c2","party":"PARENT","text":"Listen to the reading three times a week and sign the log"},{"id":"c3","party":"TEACHER","text":"Check comprehension with two questions each Friday"}]',
 'ENG', 'English', 'ENG-READ', 'Reading', 'WEEKLY'),
('11111111-1111-4111-8111-111111111105',
 'Writing Development Plan',
 'Strengthen sentence construction, paragraphing and editing through short weekly pieces.',
 'LITERACY',
 '[{"id":"c1","party":"STUDENT","text":"Write one short paragraph three times a week"},{"id":"c2","party":"TEACHER","text":"Give focused feedback on one writing goal each week"},{"id":"c3","party":"PARENT","text":"Read the week''s writing and note one thing that improved"}]',
 'ENG', 'English', 'ENG-WRITE', 'Writing', 'WEEKLY'),
('11111111-1111-4111-8111-111111111106',
 'Number Sense Recovery',
 'Rebuild place value, operations and mental strategies with daily practice.',
 'NUMERACY',
 '[{"id":"c1","party":"STUDENT","text":"Complete 10 number practice questions each school day"},{"id":"c2","party":"TEACHER","text":"Review errors with the learner twice a week"},{"id":"c3","party":"PARENT","text":"Check that practice is complete on Wednesday and Friday"}]',
 'MAT', 'Mathematics', 'MAT-NUM', 'Numbers', 'WEEKLY'),
('11111111-1111-4111-8111-111111111107',
 'Fractions Recovery Plan',
 'Target equivalence, operations and real-life fraction problems.',
 'NUMERACY',
 '[{"id":"c1","party":"STUDENT","text":"Practise one fraction set every day"},{"id":"c2","party":"TEACHER","text":"Re-teach the weakest fraction skill each Monday"},{"id":"c3","party":"PARENT","text":"Use cooking or shopping to ask one fraction question a week"}]',
 'MAT', 'Mathematics', 'MAT-FRAC', 'Fractions, Decimals and Percentages', 'WEEKLY'),
('11111111-1111-4111-8111-111111111108',
 'Scientific Inquiry Plan',
 'Strengthen observation, questioning and evidence recording in science.',
 'SCIENCE',
 '[{"id":"c1","party":"STUDENT","text":"Record one observation or question from science each week"},{"id":"c2","party":"TEACHER","text":"Provide one guided practical every two weeks"},{"id":"c3","party":"PARENT","text":"Ask the learner to explain one science idea at home"}]',
 'INTS', 'Integrated Science', 'SCI-SKILL', 'Scientific Skills', 'FORTNIGHTLY'),
('11111111-1111-4111-8111-111111111109',
 'Kiswahili Reading Plan',
 'Grow reading confidence and comprehension in Kiswahili.',
 'LITERACY',
 '[{"id":"c1","party":"STUDENT","text":"Soma kwa dakika 15 kila siku"},{"id":"c2","party":"PARENT","text":"Sikiliza usomaji mara tatu kwa wiki"},{"id":"c3","party":"TEACHER","text":"Uliza maswali mawili ya ufahamu kila Ijumaa"}]',
 'KIS', 'Kiswahili', 'KIS-KUSOMA', 'Kusoma na Kuelewa', 'WEEKLY'),
('11111111-1111-4111-8111-111111111110',
 'Citizenship and Responsibilities',
 'Connect classroom learning to rights, duties and community action.',
 'CITIZENSHIP',
 '[{"id":"c1","party":"STUDENT","text":"Complete one community or school responsibility each week"},{"id":"c2","party":"TEACHER","text":"Discuss one rights and responsibilities case every two weeks"},{"id":"c3","party":"PARENT","text":"Talk with the learner about one family or community duty"}]',
 'SST', 'Social Studies', 'SST-CITIZEN', 'Citizenship', 'FORTNIGHTLY'),
('11111111-1111-4111-8111-111111111111',
 'Exam Readiness Plan',
 'Turn past-paper practice into a steady revision routine with weekly review.',
 'ASSESSMENT',
 '[{"id":"c1","party":"STUDENT","text":"Complete one timed practice section each week"},{"id":"c2","party":"TEACHER","text":"Mark the practice and name the next revision focus"},{"id":"c3","party":"PARENT","text":"Protect two quiet revision evenings each week"}]',
 'MAT', 'Mathematics', 'MAT-ALG', 'Algebra', 'WEEKLY'),
('11111111-1111-4111-8111-111111111112',
 'Attendance and Punctuality Plan',
 'Remove barriers to regular attendance and recognise steady improvement.',
 'ATTENDANCE',
 '[{"id":"c1","party":"STUDENT","text":"Arrive before the bell every school day"},{"id":"c2","party":"PARENT","text":"Confirm the morning routine and inform the teacher of any absence"},{"id":"c3","party":"TEACHER","text":"Check in briefly every Monday and record attendance progress"}]',
 NULL, NULL, NULL, NULL, 'WEEKLY'),
('11111111-1111-4111-8111-111111111113',
 'Home Learning Routine',
 'Build a predictable place and time for homework and revision.',
 'ENGAGEMENT',
 '[{"id":"c1","party":"STUDENT","text":"Use the agreed homework time and place four days a week"},{"id":"c2","party":"PARENT","text":"Check the homework plan each evening"},{"id":"c3","party":"TEACHER","text":"Share the week''s homework plan every Monday"}]',
 NULL, NULL, NULL, NULL, 'WEEKLY'),
('11111111-1111-4111-8111-111111111114',
 'Vocabulary Across Subjects',
 'Deliberately practise subject vocabulary in speaking and writing.',
 'LITERACY',
 '[{"id":"c1","party":"STUDENT","text":"Learn and use five new subject words each week"},{"id":"c2","party":"TEACHER","text":"Include the words in one lesson task each week"},{"id":"c3","party":"PARENT","text":"Ask the learner to use the words in a sentence at home"}]',
 'ENG', 'English', 'ENG-VOCAB', 'Vocabulary', 'FORTNIGHTLY');
