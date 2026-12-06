-- V62: prerequisite edges between the caller's own materials. Edges are guidance;
-- the server rejects self-references and cycles before saving.
CREATE TABLE material_prerequisites (
    id                      uuid PRIMARY KEY,
    material_id             uuid NOT NULL REFERENCES learning_content (id) ON DELETE CASCADE,
    prerequisite_material_id uuid NOT NULL REFERENCES learning_content (id) ON DELETE CASCADE,
    created_at              timestamp with time zone NOT NULL DEFAULT now(),
    updated_at              timestamp with time zone NOT NULL DEFAULT now(),
    version                 bigint NOT NULL DEFAULT 0,
    CONSTRAINT uq_material_prerequisite UNIQUE (material_id, prerequisite_material_id),
    CONSTRAINT ck_material_prerequisite_not_self CHECK (material_id <> prerequisite_material_id)
);

CREATE INDEX ix_material_prerequisites_material ON material_prerequisites (material_id);
CREATE INDEX ix_material_prerequisites_prereq ON material_prerequisites (prerequisite_material_id);
