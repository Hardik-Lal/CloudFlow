-- CloudFlow 2.0, feature 4: Kubernetes Horizontal Pod Autoscaler policies and scaling history.

CREATE TABLE autoscaling_policies (
    id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id       uuid         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id            uuid         NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    environment_id        uuid         NOT NULL REFERENCES environments (id) ON DELETE CASCADE,
    workload_name         varchar(200),
    min_replicas          integer      NOT NULL,
    max_replicas          integer      NOT NULL,
    cpu_target_percent    integer      NOT NULL,
    memory_target_percent integer,
    enabled               boolean      NOT NULL DEFAULT true,
    sync_status           varchar(20)  NOT NULL DEFAULT 'PENDING',
    last_error            text,
    current_replicas      integer,
    desired_replicas      integer,
    current_cpu_percent   integer,
    last_scale_time       timestamptz,
    last_synced_at        timestamptz,
    updated_by            uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at            timestamptz  NOT NULL DEFAULT now(),
    updated_at            timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uk_autoscaling_policies_environment UNIQUE (environment_id),
    CONSTRAINT ck_autoscaling_policies_replicas CHECK (min_replicas >= 1 AND max_replicas >= min_replicas),
    CONSTRAINT ck_autoscaling_policies_cpu CHECK (cpu_target_percent BETWEEN 10 AND 95),
    CONSTRAINT ck_autoscaling_policies_memory CHECK (memory_target_percent IS NULL OR memory_target_percent BETWEEN 10 AND 95),
    CONSTRAINT ck_autoscaling_policies_sync CHECK (sync_status IN ('PENDING', 'APPLIED', 'WAITING', 'ERROR', 'DISABLED'))
);

CREATE INDEX idx_autoscaling_policies_org ON autoscaling_policies (organization_id);
CREATE INDEX idx_autoscaling_policies_project ON autoscaling_policies (project_id);
CREATE INDEX idx_autoscaling_policies_updated_by ON autoscaling_policies (updated_by);

CREATE TABLE scaling_events (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    policy_id         uuid         NOT NULL REFERENCES autoscaling_policies (id) ON DELETE CASCADE,
    environment_id    uuid         NOT NULL REFERENCES environments (id) ON DELETE CASCADE,
    previous_replicas integer,
    desired_replicas  integer,
    current_replicas  integer,
    cpu_percent       integer,
    observed_at       timestamptz  NOT NULL,
    reason            varchar(1000) NOT NULL,
    source            varchar(20)  NOT NULL,
    CONSTRAINT ck_scaling_events_source CHECK (source IN ('HPA', 'POLICY', 'SYSTEM'))
);

CREATE INDEX idx_scaling_events_policy_time ON scaling_events (policy_id, observed_at DESC);
CREATE INDEX idx_scaling_events_environment_time ON scaling_events (environment_id, observed_at DESC);
