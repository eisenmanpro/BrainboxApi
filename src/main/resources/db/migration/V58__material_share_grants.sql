-- V58: sharing a learning material through a message or class group is an
-- explicit access grant. A private material remains author-only in the library;
-- the recipient can open the exact copy that was shared with them.
CREATE TABLE material_share_grants (
    id                uuid PRIMARY KEY,
    material_id       varchar(64) NOT NULL,
    user_id           uuid REFERENCES users (id) ON DELETE CASCADE,
    group_id          uuid REFERENCES class_groups (id) ON DELETE CASCADE,
    class_id          uuid REFERENCES teacher_classes (id) ON DELETE CASCADE,
    source_kind       varchar(24) NOT NULL,
    source_message_id varchar(80),
    created_at        timestamp with time zone NOT NULL DEFAULT now(),
    updated_at        timestamp with time zone NOT NULL DEFAULT now(),
    version           bigint NOT NULL DEFAULT 0,
    revoked_at        timestamp with time zone
);

CREATE INDEX ix_material_share_grants_material ON material_share_grants (material_id, revoked_at);
CREATE INDEX ix_material_share_grants_user ON material_share_grants (user_id, revoked_at);
CREATE INDEX ix_material_share_grants_group ON material_share_grants (group_id, revoked_at);
CREATE INDEX ix_material_share_grants_source ON material_share_grants (source_message_id);
