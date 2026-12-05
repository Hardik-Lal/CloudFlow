-- CloudFlow 2.0, feature 5: modeled cost estimates and evidence-based optimization advice.
-- All amounts are estimates from a configurable price catalog, never provider-billed costs.

CREATE TABLE cloud_pricing_rates (
    id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider       varchar(30)    NOT NULL,
    region         varchar(50)    NOT NULL,
    resource_type  varchar(20)    NOT NULL,
    unit           varchar(30)    NOT NULL,
    currency       varchar(3)     NOT NULL,
    rate           numeric(14, 8) NOT NULL,
    effective_from date           NOT NULL,
    effective_to   date,
    source         varchar(500)   NOT NULL,
    created_at     timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT ck_cloud_pricing_rates_type CHECK (resource_type IN ('CPU', 'MEMORY', 'STORAGE')),
    CONSTRAINT ck_cloud_pricing_rates_rate CHECK (rate >= 0),
    CONSTRAINT uk_cloud_pricing_rates UNIQUE (provider, region, resource_type, effective_from)
);

-- Seed catalog: AWS Fargate (Linux/x86) and EBS gp3 list prices for us-east-1 as entered when
-- CloudFlow 2.0 was built. They are planning values; update them from the provider's price list.
INSERT INTO cloud_pricing_rates (provider, region, resource_type, unit, currency, rate, effective_from, source) VALUES
    ('AWS', 'us-east-1', 'CPU', 'vCPU-hour', 'USD', 0.04048, DATE '2026-01-01',
     'AWS Fargate on-demand list price, Linux/x86, us-east-1 (catalog seed; verify before use)'),
    ('AWS', 'us-east-1', 'MEMORY', 'GB-hour', 'USD', 0.004445, DATE '2026-01-01',
     'AWS Fargate on-demand list price, Linux/x86, us-east-1 (catalog seed; verify before use)'),
    ('AWS', 'us-east-1', 'STORAGE', 'GB-month', 'USD', 0.08, DATE '2026-01-01',
     'Amazon EBS gp3 list price, us-east-1 (catalog seed; verify before use)');

CREATE TABLE resource_cost_records (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   uuid           NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id        uuid           NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    environment_id    uuid REFERENCES environments (id) ON DELETE CASCADE,
    preview_id        uuid REFERENCES preview_environments (id) ON DELETE CASCADE,
    calculation_id    uuid           NOT NULL,
    period_start      timestamptz    NOT NULL,
    period_end        timestamptz    NOT NULL,
    resource_type     varchar(20)    NOT NULL,
    quantity          numeric(14, 4) NOT NULL,
    unit              varchar(30)    NOT NULL,
    billable_hours    numeric(10, 2) NOT NULL,
    estimated_cost    numeric(14, 4) NOT NULL,
    currency          varchar(3)     NOT NULL,
    pricing_rate_id   uuid           NOT NULL REFERENCES cloud_pricing_rates (id),
    assumptions_json  jsonb          NOT NULL,
    created_at        timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT ck_resource_cost_records_type CHECK (resource_type IN ('CPU', 'MEMORY', 'STORAGE'))
);

CREATE INDEX idx_resource_cost_records_project_time ON resource_cost_records (project_id, created_at DESC);
CREATE INDEX idx_resource_cost_records_calculation ON resource_cost_records (calculation_id);
CREATE INDEX idx_resource_cost_records_org ON resource_cost_records (organization_id);
CREATE INDEX idx_resource_cost_records_environment ON resource_cost_records (environment_id);
CREATE INDEX idx_resource_cost_records_preview ON resource_cost_records (preview_id);
CREATE INDEX idx_resource_cost_records_rate ON resource_cost_records (pricing_rate_id);

CREATE TABLE cost_optimization_recommendations (
    id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id       uuid           NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id            uuid           NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    environment_id        uuid REFERENCES environments (id) ON DELETE CASCADE,
    preview_id            uuid REFERENCES preview_environments (id) ON DELETE CASCADE,
    recommendation_type   varchar(30)    NOT NULL,
    title                 varchar(300)   NOT NULL,
    summary               text           NOT NULL,
    evidence_json         jsonb          NOT NULL,
    estimated_savings_low  numeric(14, 4) NOT NULL,
    estimated_savings_high numeric(14, 4) NOT NULL,
    currency              varchar(3)     NOT NULL,
    status                varchar(20)    NOT NULL,
    explanation           text,
    explanation_mode      varchar(10),
    reviewed_by           uuid REFERENCES users (id) ON DELETE SET NULL,
    reviewed_at           timestamptz,
    review_note           varchar(1000),
    created_at            timestamptz    NOT NULL DEFAULT now(),
    updated_at            timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT ck_cost_recommendations_type CHECK (recommendation_type IN (
        'CPU_RIGHTSIZE', 'MEMORY_RIGHTSIZE', 'PREVIEW_CLEANUP', 'REPLICA_REVIEW')),
    CONSTRAINT ck_cost_recommendations_status CHECK (status IN ('OPEN', 'ACCEPTED', 'DISMISSED', 'APPLIED', 'RESOLVED')),
    CONSTRAINT ck_cost_recommendations_savings CHECK (estimated_savings_low <= estimated_savings_high)
);

CREATE INDEX idx_cost_recommendations_project ON cost_optimization_recommendations (project_id, status);
CREATE INDEX idx_cost_recommendations_org ON cost_optimization_recommendations (organization_id);
CREATE INDEX idx_cost_recommendations_environment ON cost_optimization_recommendations (environment_id);
CREATE INDEX idx_cost_recommendations_preview ON cost_optimization_recommendations (preview_id);
CREATE INDEX idx_cost_recommendations_reviewed_by ON cost_optimization_recommendations (reviewed_by);
