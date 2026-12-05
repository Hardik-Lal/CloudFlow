-- CloudFlow 2.0, feature 1: the AI DevOps agent. A session is one user's conversation about one
-- project. The model only proposes allowlisted tools; every action, its approval and its result
-- are stored here so the trail can be audited.

CREATE TABLE agent_sessions (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id      uuid        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title           varchar(120),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_agent_sessions_project_user ON agent_sessions (project_id, user_id, updated_at DESC);
CREATE INDEX idx_agent_sessions_organization ON agent_sessions (organization_id);
CREATE INDEX idx_agent_sessions_user ON agent_sessions (user_id);

CREATE TABLE agent_actions (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id      uuid        NOT NULL REFERENCES agent_sessions (id) ON DELETE CASCADE,
    organization_id uuid        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id      uuid        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    environment_id  uuid REFERENCES environments (id) ON DELETE SET NULL,
    environment_type varchar(20),
    tool_name       varchar(40) NOT NULL,
    arguments_json  jsonb       NOT NULL DEFAULT '{}',
    status          varchar(20) NOT NULL,
    risk            varchar(10) NOT NULL,
    planner_mode    varchar(10) NOT NULL,
    requested_by    uuid REFERENCES users (id) ON DELETE SET NULL,
    result_summary  text,
    result_json     jsonb,
    deployment_id   uuid REFERENCES deployments (id) ON DELETE SET NULL,
    correlation_id  uuid        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    completed_at    timestamptz,
    CONSTRAINT ck_agent_actions_status CHECK (status IN
        ('PROPOSED', 'AWAITING_APPROVAL', 'APPROVED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'REJECTED', 'EXPIRED')),
    CONSTRAINT ck_agent_actions_risk CHECK (risk IN ('LOW', 'MEDIUM', 'HIGH')),
    CONSTRAINT ck_agent_actions_mode CHECK (planner_mode IN ('LLM', 'RULES')),
    CONSTRAINT uq_agent_actions_correlation UNIQUE (correlation_id)
);

CREATE INDEX idx_agent_actions_session ON agent_actions (session_id, created_at);
CREATE INDEX idx_agent_actions_project_status ON agent_actions (project_id, status);
CREATE INDEX idx_agent_actions_organization ON agent_actions (organization_id);
CREATE INDEX idx_agent_actions_environment ON agent_actions (environment_id);
CREATE INDEX idx_agent_actions_requested_by ON agent_actions (requested_by);
CREATE INDEX idx_agent_actions_deployment ON agent_actions (deployment_id);

CREATE TABLE agent_messages (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id        uuid         NOT NULL REFERENCES agent_sessions (id) ON DELETE CASCADE,
    role              varchar(10)  NOT NULL,
    content_redacted  text         NOT NULL,
    action_id         uuid REFERENCES agent_actions (id) ON DELETE SET NULL,
    -- Set by the client so a retried request is answered once (see AgentService#send).
    client_message_id uuid,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_agent_messages_role CHECK (role IN ('USER', 'AGENT')),
    CONSTRAINT uq_agent_messages_client_id UNIQUE (session_id, client_message_id)
);

CREATE INDEX idx_agent_messages_session ON agent_messages (session_id, created_at);
CREATE INDEX idx_agent_messages_action ON agent_messages (action_id);

CREATE TABLE agent_action_approvals (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    action_id     uuid        NOT NULL REFERENCES agent_actions (id) ON DELETE CASCADE,
    requested_by  uuid REFERENCES users (id) ON DELETE SET NULL,
    -- The permission the approver must hold, e.g. DEPLOYMENT_TRIGGER_PRODUCTION.
    required_permission varchar(40) NOT NULL,
    decided_by    uuid REFERENCES users (id) ON DELETE SET NULL,
    status        varchar(20) NOT NULL,
    expires_at    timestamptz NOT NULL,
    decided_at    timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_agent_approvals_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    CONSTRAINT uq_agent_approvals_action UNIQUE (action_id)
);

CREATE INDEX idx_agent_approvals_requested_by ON agent_action_approvals (requested_by);
CREATE INDEX idx_agent_approvals_decided_by ON agent_action_approvals (decided_by);
