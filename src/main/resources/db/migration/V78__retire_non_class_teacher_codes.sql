-- Only a verified class teacher/coordinator who owns a class may hold a student-usable CTC.
-- Normal teachers and ICT admins got a code under the old signup model; retire those codes so
-- a learner can never join with them. A later class assignment issues a fresh code.
UPDATE teacher_codes
SET active = false
WHERE active = true
  AND teacher_user_id IN (
      SELECT id FROM users
      WHERE sub_role IS NULL
         OR sub_role NOT IN ('CTEACHER', 'GRADE_COORDINATOR')
  );
