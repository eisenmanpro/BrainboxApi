-- V89: conference display fields the web already sends.
--
-- GRADE_COORDINATOR is 17 characters, but conference_slots.created_by_role was
-- varchar(16); creating a slot as a coordinator hit the database check and
-- surfaced as the opaque "Operation conflicts with existing data" 409.
-- The cancellation dialog allows 300 characters while the column was 255, so a
-- long reason failed the same way. Widen both to match the client contract.

ALTER TABLE conference_slots ALTER COLUMN created_by_role TYPE varchar(32);
ALTER TABLE conference_slots ALTER COLUMN cancellation_reason TYPE varchar(300);
