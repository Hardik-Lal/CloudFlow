-- CloudFlow 2.0, feature 3: canary deployments with metric-gated traffic shifting.

-- A canary deployment runs next to the stable one (status CANARY) until it is promoted or aborted.
ALTER TABLE deployments DROP CONSTRAINT ck_deployments_trigger_type;
ALTER TABLE deployments ADD CONSTRAINT ck_deployments_trigger_type
    CHECK (trigger_type IN ('MANUAL', 'PIPELINE', 'ROLLBACK', 'CANARY'));
ALTER TABLE deployments DROP CONSTRAINT ck_deployments_status;
ALTER TABLE deployments ADD CONSTRAINT ck_deployments_status CHECK (status IN (
    'QUEUED', 'BUILDING', 'DEPLOYING', 'HEALTH_CHECK', 'CANARY',
    'SUCCEEDED', 'FAILED', 'CANCELLED', 'ROLLED_BACK'));
DROP INDEX uk_deployments_environment_in_progress;
CREATE UNIQUE INDEX uk_deployments_environment_in_progress ON deployments (environment_id)
    WHERE status IN ('QUEUED', 'BUILDING', 'DEPLOYING', 'HEALTH_CHECK', 'CANARY');

-- Extra, non-secret variables for this deployment only (e.g. FAIL_RATE for a faulty canary demo).
ALTER TABLE deployments ADD COLUMN extra_variables jsonb NOT NULL DEFAULT '{}'::jsonb;

CREATE TABLE canary_rollouts (
    id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id         uuid         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id              uuid         NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    environment_id          uuid         NOT NULL REFERENCES environments (id) ON DELETE CASCADE,
    stable_deployment_id    uuid         NOT NULL REFERENCES deployments (id) ON DELETE CASCADE,
    canary_deployment_id    uuid         NOT NULL REFERENCES deployments (id) ON DELETE CASCADE,
    status                  varchar(20)  NOT NULL,
    current_stage           integer      NOT NULL DEFAULT 0,
    -- Traffic weights of the stages, e.g. [10, 50, 100], and the gate thresholds used.
    stage_weights           jsonb        NOT NULL,
    policy                  jsonb        NOT NULL,
    synthetic_traffic       boolean      NOT NULL DEFAULT false,
    canary_weight           integer      NOT NULL DEFAULT 0,
    started_by              uuid REFERENCES users (id) ON DELETE SET NULL,
    decided_by              uuid REFERENCES users (id) ON DELETE SET NULL,
    started_at              timestamptz  NOT NULL DEFAULT now(),
    completed_at            timestamptz,
    failure_reason          text,
    created_at              timestamptz  NOT NULL DEFAULT now(),
    updated_at              timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_canary_rollouts_status CHECK (status IN (
        'STARTING', 'PROGRESSING', 'PAUSED', 'SUCCEEDED', 'FAILED', 'ROLLED_BACK')),
    CONSTRAINT ck_canary_rollouts_weight CHECK (canary_weight BETWEEN 0 AND 100)
);

CREATE INDEX idx_canary_rollouts_org ON canary_rollouts (organization_id);
CREATE INDEX idx_canary_rollouts_project ON canary_rollouts (project_id, created_at DESC);
CREATE INDEX idx_canary_rollouts_environment ON canary_rollouts (environment_id, created_at DESC);
CREATE INDEX idx_canary_rollouts_stable ON canary_rollouts (stable_deployment_id);
CREATE INDEX idx_canary_rollouts_canary ON canary_rollouts (canary_deployment_id);
CREATE INDEX idx_canary_rollouts_started_by ON canary_rollouts (started_by);
CREATE INDEX idx_canary_rollouts_decided_by ON canary_rollouts (decided_by);
-- At most one unfinished rollout per environment.
CREATE UNIQUE INDEX uk_canary_rollouts_environment_active ON canary_rollouts (environment_id)
    WHERE status IN ('STARTING', 'PROGRESSING', 'PAUSED');

CREATE TABLE canary_rollout_stages (
    id                     uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    rollout_id             uuid         NOT NULL REFERENCES canary_rollouts (id) ON DELETE CASCADE,
    stage_number           integer      NOT NULL,
    stable_weight          integer      NOT NULL,
    canary_weight          integer      NOT NULL,
    observation_started_at timestamptz,
    observation_ended_at   timestamptz,
    metrics_json           jsonb        NOT NULL DEFAULT '{}'::jsonb,
    decision               varchar(20)  NOT NULL,
    decision_reason        text,
    decided_by             uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at             timestamptz  NOT NULL DEFAULT now(),
    updated_at             timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uk_canary_rollout_stages UNIQUE (rollout_id, stage_number),
    CONSTRAINT ck_canary_rollout_stages_decision CHECK (decision IN (
        'OBSERVING', 'PROMOTED', 'ABORTED', 'PAUSED', 'COMPLETED'))
);

CREATE INDEX idx_canary_rollout_stages_decided_by ON canary_rollout_stages (decided_by);
