-- V60: per-learner time-on-content. A client session is upserted by
-- (user_id, client_session_id); repeated flushes keep the largest active time,
-- so retries and offline replays never double-count.
CREATE TABLE learning_content_sessions (
    id                uuid PRIMARY KEY,
    user_id           uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    post_id           uuid NOT NULL REFERENCES learning_posts (id) ON DELETE CASCADE,
    material_id       uuid REFERENCES learning_content (id) ON DELETE SET NULL,
    client_session_id varchar(120) NOT NULL,
    started_at        timestamp with time zone NOT NULL,
    ended_at          timestamp with time zone NOT NULL,
    active_seconds    integer NOT NULL,
    created_at        timestamp with time zone NOT NULL DEFAULT now(),
    updated_at        timestamp with time zone NOT NULL DEFAULT now(),
    version           bigint NOT NULL DEFAULT 0,
    CONSTRAINT uq_learning_session_client UNIQUE (user_id, client_session_id)
);

CREATE INDEX ix_learning_sessions_post_ended ON learning_content_sessions (post_id, ended_at);
CREATE INDEX ix_learning_sessions_material_ended ON learning_content_sessions (material_id, ended_at);
CREATE INDEX ix_learning_sessions_user_post ON learning_content_sessions (user_id, post_id);
