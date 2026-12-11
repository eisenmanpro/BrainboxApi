-- V72: long practice-paper codes
--
-- Generated practice papers use `gen:` + generation key (up to 80 chars), while
-- the homework link column stopped at 64. Raise the homework paper-code column to
-- the same 80-character budget so a library paper can actually be assigned.
ALTER TABLE homework ALTER COLUMN related_paper_code TYPE varchar(80);
