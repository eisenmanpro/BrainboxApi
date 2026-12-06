-- A direct message can carry a learning material reference. The sender must be
-- able to read the material at send time; the reference is informational and does
-- not itself grant the recipient access beyond the material's own visibility.
ALTER TABLE messages ADD COLUMN related_material_id VARCHAR(36);
CREATE INDEX idx_messages_related_material ON messages (related_material_id, sender_id);
