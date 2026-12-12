-- V80: homework question-set delivery and linked-exam grading.
--
-- Inline questions now carry a stable client id so editing a homework (including
-- an Android client that does not send the questions array) never regenerates or
-- deletes the questions and orphans submitted answers.
ALTER TABLE homework_questions ADD COLUMN client_id varchar(128);
UPDATE homework_questions SET client_id = id::text WHERE client_id IS NULL;
CREATE UNIQUE INDEX uq_homework_question_client ON homework_questions (homework_id, client_id);

-- A graded question set can be delivered as a published exam instead of inline
-- questions. The link keeps the homework and the exam submission traceable so a
-- teacher sees the exam score on the homework roster.
ALTER TABLE homework ADD COLUMN related_exam_id varchar(64);
CREATE INDEX ix_homework_related_exam ON homework (related_exam_id);

ALTER TABLE homework_submissions ADD COLUMN linked_exam_submission_id uuid;
CREATE INDEX ix_homework_submission_linked_exam ON homework_submissions (linked_exam_submission_id);
