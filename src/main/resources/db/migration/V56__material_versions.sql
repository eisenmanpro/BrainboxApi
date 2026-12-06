-- Server-backed published version history. A snapshot is the teacher payload
-- JSON so restore keeps block metadata (checkpoints, callouts, attachments).
CREATE TABLE material_versions (
    id UUID PRIMARY KEY,
    material_id UUID NOT NULL,
    post_id UUID NOT NULL,
    created_by UUID NOT NULL,
    version_no INTEGER NOT NULL,
    post_snapshot TEXT NOT NULL,
    blocks_snapshot TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL
);
CREATE INDEX idx_material_versions_material ON material_versions (material_id, version_no DESC);
