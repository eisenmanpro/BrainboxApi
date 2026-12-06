-- Class-group messages can carry a learning material reference (homework-style
-- sharing inside the conversation). Usage analytics joins on this column.
ALTER TABLE class_group_messages ADD COLUMN related_material_id VARCHAR(36);
CREATE INDEX idx_class_group_messages_related_material ON class_group_messages (related_material_id, sender_id);
