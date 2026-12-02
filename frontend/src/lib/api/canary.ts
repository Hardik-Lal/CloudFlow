import { apiFetch } from "./client";
import type { EnvironmentType } from "./types";

export type RolloutStatus =
  "STARTING" | "PROGRESSING" | "PAUSED" | "SUCCEEDED" | "FAILED" | "ROLLED_BACK";

export type StageDecision = "OBSERVING" | "PROMOTED" | "ABORTED" | "PAUSED" | "COMPLETED";

export interface CanaryPolicy {
  observationSeconds: number;
  minRequests: number;
  maxErrorRatePercent: number;
  maxP95LatencyMs: number;
  latencyRatio: number;
  maxCpuPercent: number;
}

export interface CanaryStage {
  stageNumber: number;
  stableWeight: number;
  canaryWeight: number;
  observationStartedAt: string | null;
  observationEndedAt: string | null;
  /** Measured evidence: requests, error rates, P95 latency, CPU for canary and stable. */
  metrics: Record<string, unknown> | null;
  decision: StageDecision;
  decisionReason: string | null;
  decidedBy: string | null;
}

export interface CanaryRollout {
  id: string;
  projectId: string;
  environmentId: string;
  environmentType: EnvironmentType;
  stableDeploymentId: string;
  stableCommitSha: string | null;
  canaryDeploymentId: string;
  canaryCommitSha: string | null;
  canaryDeploymentStatus: string | null;
  status: RolloutStatus;
  currentStage: number;
  stageWeights: number[];
  canaryWeight: number;
  policy: CanaryPolicy;
  syntheticTraffic: boolean;
  extraVariableKeys: string[];
  routeUrl: string | null;
  startedBy: string | null;
  decidedBy: string | null;
  startedAt: string;
  completedAt: string | null;
  failureReason: string | null;
  stages: CanaryStage[];
}

export interface StartCanaryInput {
  commitSha?: string;
  stages?: number[];
  observationSeconds?: number;
  minRequests?: number;
  maxErrorRatePercent?: number;
  maxP95LatencyMs?: number;
  maxCpuPercent?: number;
  extraVariables?: Record<string, string>;
  syntheticTraffic?: boolean;
}

export const ACTIVE_ROLLOUT_STATUSES: readonly RolloutStatus[] = [
  "STARTING",
  "PROGRESSING",
  "PAUSED",
];

export const canaryApi = {
  forEnvironment: (environmentId: string) =>
    apiFetch<CanaryRollout[]>(`/api/v1/environments/${environmentId}/canary-rollouts`),
  forProject: (projectId: string) =>
    apiFetch<CanaryRollout[]>(`/api/v1/projects/${projectId}/canary-rollouts`),
  get: (rolloutId: string) => apiFetch<CanaryRollout>(`/api/v1/canary-rollouts/${rolloutId}`),
  start: (environmentId: string, input: StartCanaryInput) =>
    apiFetch<CanaryRollout>(`/api/v1/environments/${environmentId}/canary-rollouts`, {
      method: "POST",
      body: input,
    }),
  pause: (rolloutId: string) =>
    apiFetch<CanaryRollout>(`/api/v1/canary-rollouts/${rolloutId}/pause`, { method: "POST" }),
  resume: (rolloutId: string) =>
    apiFetch<CanaryRollout>(`/api/v1/canary-rollouts/${rolloutId}/resume`, { method: "POST" }),
  rollback: (rolloutId: string) =>
    apiFetch<CanaryRollout>(`/api/v1/canary-rollouts/${rolloutId}/rollback`, { method: "POST" }),
};
