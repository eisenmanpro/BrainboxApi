-- V81: published quizzes project into the learning hub.
--
-- A quiz is an exam. The projection is one learning post (and one QUIZ block)
-- per exam, found by source_exam_id so publish/update/archive is idempotent.
ALTER TABLE learning_posts ADD COLUMN source_exam_id uuid;
CREATE UNIQUE INDEX uq_learning_post_source_exam ON learning_posts (source_exam_id);
