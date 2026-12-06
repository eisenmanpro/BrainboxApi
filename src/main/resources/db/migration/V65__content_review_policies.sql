-- V65: review triggers and publication authority. A policy can be global or
-- scoped to a task type, subject or grade; the most specific scope wins.
CREATE TABLE content_review_policies (
    id                         uuid PRIMARY KEY,
    scope_kind                 varchar(16) NOT NULL,
    scope_value                varchar(128) NOT NULL DEFAULT '',
    require_human_review       boolean NOT NULL DEFAULT false,
    auto_approve_enabled       boolean NOT NULL DEFAULT true,
    min_validator_score        double precision NOT NULL DEFAULT 1.0,
    min_questions              integer NOT NULL DEFAULT 8,
    min_critic_confidence      double precision NOT NULL DEFAULT 0.90,
    answer_key_min_agreement   double precision NOT NULL DEFAULT 1.0,
    audit_sample_percent       double precision NOT NULL DEFAULT 2.0,
    quorum_required            integer NOT NULL DEFAULT 2,
    reviewer_roles             text NOT NULL DEFAULT '[]',
    publish_authority          varchar(16) NOT NULL DEFAULT 'AUTO',
    created_by                 uuid REFERENCES users (id) ON DELETE SET NULL,
    updated_by                 uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at                 timestamp with time zone NOT NULL DEFAULT now(),
    updated_at                 timestamp with time zone NOT NULL DEFAULT now(),
    version                    bigint NOT NULL DEFAULT 0,
    CONSTRAINT uq_content_review_policy_scope UNIQUE (scope_kind, scope_value)
);
