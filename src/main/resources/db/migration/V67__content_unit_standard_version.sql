-- The teacher generation form submits `ke-cbc-content-v1` (17 chars). The
-- content_units column was varchar(16) while batches and schedules already
-- accepted the same value at 32, so teacher jobs failed after the model call.
ALTER TABLE content_units
    ALTER COLUMN standard_version TYPE varchar(64);
