-- A school-generated temporary PIN must be changed by the learner at the next sign-in.
-- The flag is false for every normal credential change and for self-service resets, where
-- the user chose the new credential themselves.
ALTER TABLE users ADD COLUMN IF NOT EXISTS must_change_credential boolean NOT NULL DEFAULT false;
