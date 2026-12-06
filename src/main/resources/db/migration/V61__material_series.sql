-- V61: ordered series of materials. A material stays independent; the series is
-- guidance and never changes visibility or access.
CREATE TABLE material_series (
    id          uuid PRIMARY KEY,
    teacher_id  uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    school_id   uuid REFERENCES schools (id) ON DELETE SET NULL,
    title       varchar(160) NOT NULL,
    description text,
    subject     varchar(128),
    grade_level varchar(64),
    created_at  timestamp with time zone NOT NULL DEFAULT now(),
    updated_at  timestamp with time zone NOT NULL DEFAULT now(),
    version     bigint NOT NULL DEFAULT 0
);

CREATE TABLE material_series_items (
    id          uuid PRIMARY KEY,
    series_id   uuid NOT NULL REFERENCES material_series (id) ON DELETE CASCADE,
    material_id uuid NOT NULL REFERENCES learning_content (id) ON DELETE CASCADE,
    position    integer NOT NULL,
    created_at  timestamp with time zone NOT NULL DEFAULT now(),
    updated_at  timestamp with time zone NOT NULL DEFAULT now(),
    version     bigint NOT NULL DEFAULT 0,
    CONSTRAINT uq_material_series_item UNIQUE (series_id, material_id),
    CONSTRAINT uq_material_series_material UNIQUE (material_id)
);

CREATE INDEX ix_material_series_teacher ON material_series (teacher_id, updated_at DESC);
CREATE INDEX ix_material_series_items_material ON material_series_items (material_id);
CREATE INDEX ix_material_series_items_order ON material_series_items (series_id, position);
