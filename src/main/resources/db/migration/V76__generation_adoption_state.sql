-- Generation adoption state and wider typed strands.
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS adopted_at timestamp with time zone;
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS adopted_kind varchar(16);

ALTER TABLE content_units ALTER COLUMN cbc_strand TYPE varchar(128);
ALTER TABLE content_units ALTER COLUMN cbc_sub_strand TYPE varchar(128);
