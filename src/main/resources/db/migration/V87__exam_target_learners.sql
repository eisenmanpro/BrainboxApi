-- V87: targeted (learner-scoped) quizzes and exams.
--
-- A quiz linked to a targeted homework must not become visible to the whole
-- class: the homework names the learners who may open it, so the exam carries
-- the same audience. An empty/NULL list keeps the previous class/school-wide
-- behaviour. The JSON array mirrors homework.assigned_student_ids.
ALTER TABLE exams ADD COLUMN IF NOT EXISTS assigned_student_ids text;
