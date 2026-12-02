-- CloudFlow 2.0, feature 2: temporary preview environments for GitHub pull requests.

-- Every GitHub webhook delivery id is stored once, so a redelivered event is never processed twice.
CREATE TABLE github_webhook_deliveries (
    delivery_id varchar(100) PRIMARY KEY,
    event       varchar(50)  NOT NULL,
    action      varchar(50),
    received_at timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_github_webhook_deliveries_received ON github_webhook_deliveries (received_at);

CREATE TABLE preview_environments (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id          uuid         NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    -- The environment whose build settings (template, port, health path) the preview reuses.
    base_environment_id uuid REFERENCES environments (id) ON DELETE SET NULL,
    pull_request_number integer      NOT NULL,
    pull_request_title  varchar(500),
    pull_request_url    varchar(500),
    author_login        varchar(100),
    branch_name         varchar(255) NOT NULL,
    commit_sha          varchar(40)  NOT NULL,
    deployed_commit_sha varchar(40),
    namespace           varchar(63),
    target              varchar(20)  NOT NULL,
    image_tag           varchar(500),
    workload_id         varchar(200),
    workload_name       varchar(200),
    host_port           integer,
    container_port      integer,
    preview_url         varchar(500),
    direct_url          varchar(500),
    status              varchar(20)  NOT NULL,
    cleanup_status      varchar(20)  NOT NULL DEFAULT 'NONE',
    error_summary       text,
    log_tail            text,
    triggered_by        uuid REFERENCES users (id) ON DELETE SET NULL,
    trigger_source      varchar(20)  NOT NULL,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    last_activity_at    timestamptz  NOT NULL DEFAULT now(),
    expires_at          timestamptz  NOT NULL,
    ready_at            timestamptz,
    deleted_at          timestamptz,
    CONSTRAINT uk_preview_environments_project_pr UNIQUE (project_id, pull_request_number),
    CONSTRAINT ck_preview_environments_status CHECK (status IN (
        'QUEUED', 'BUILDING', 'DEPLOYING', 'READY', 'FAILED', 'CLEANING', 'DELETED')),
    CONSTRAINT ck_preview_environments_cleanup CHECK (cleanup_status IN ('NONE', 'PENDING', 'DONE', 'FAILED')),
    CONSTRAINT ck_preview_environments_target CHECK (target IN ('DOCKER', 'KUBERNETES')),
    CONSTRAINT ck_preview_environments_source CHECK (trigger_source IN ('WEBHOOK', 'MANUAL'))
);

CREATE INDEX idx_preview_environments_org ON preview_environments (organization_id);
CREATE INDEX idx_preview_environments_base_env ON preview_environments (base_environment_id);
CREATE INDEX idx_preview_environments_triggered_by ON preview_environments (triggered_by);
CREATE INDEX idx_preview_environments_expiry ON preview_environments (expires_at) WHERE status <> 'DELETED';
