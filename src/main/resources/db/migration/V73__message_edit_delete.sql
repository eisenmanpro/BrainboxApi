-- V73: message editing and per-user deletion
--
-- Group messages are one shared row, so "delete for me" needs a per-user hide
-- table; "delete for everyone" removes the row. Direct messages already have one
-- row per account, so "delete for me" removes that copy and "delete for everyone"
-- removes the whole msgGroup. Edits are recorded with edited_at so clients can
-- show the edited marker without rewriting the original timestamp.

ALTER TABLE class_group_messages ADD COLUMN IF NOT EXISTS edited_at timestamp with time zone;
ALTER TABLE messages ADD COLUMN IF NOT EXISTS edited_at timestamp with time zone;

CREATE TABLE IF NOT EXISTS class_group_message_hides (
    id          uuid PRIMARY KEY,
    message_id  uuid NOT NULL REFERENCES class_group_messages (id) ON DELETE CASCADE,
    user_id     uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at  timestamp with time zone NOT NULL DEFAULT now(),
    updated_at  timestamp with time zone NOT NULL DEFAULT now(),
    version     bigint NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_group_message_hide
    ON class_group_message_hides (message_id, user_id);
CREATE INDEX IF NOT EXISTS ix_group_message_hide_user
    ON class_group_message_hides (user_id);
