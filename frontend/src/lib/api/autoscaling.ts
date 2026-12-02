import { apiFetch } from "./client";
import type { EnvironmentType } from "./types";

export type SyncStatus = "PENDING" | "APPLIED" | "WAITING" | "ERROR" | "DISABLED";

export interface Autoscaling {
  environmentId: string;
  environmentType: EnvironmentType;
  target: "DOCKER" | "KUBERNETES";
  /** False with a reason when this environment cannot autoscale (e.g. Docker target). */
  available: boolean;
  unavailableReason: string | null;
  configured: boolean;
  enabled: boolean;
  minReplicas: number | null;
  maxReplicas: number | null;
  cpuTargetPercent: number | null;
  memoryTargetPercent: number | null;
  syncStatus: SyncStatus | null;
  lastError: string | null;
  workloadName: string | null;
  currentReplicas: number | null;
  desiredReplicas: number | null;
  currentCpuPercent: number | null;
  lastScaleTime: string | null;
  lastSyncedAt: string | null;
  metricsAvailable: boolean | null;
}

export interface ScalingEvent {
  id: number;
  previousReplicas: number | null;
  desiredReplicas: number | null;
  currentReplicas: number | null;
  cpuPercent: number | null;
  observedAt: string;
  reason: string;
  source: "HPA" | "POLICY" | "SYSTEM";
}

export interface UpdateAutoscalingInput {
  minReplicas: number;
  maxReplicas: number;
  cpuTargetPercent: number;
  memoryTargetPercent?: number | null;
}

export const autoscalingApi = {
  forProject: (projectId: string) =>
    apiFetch<Autoscaling[]>(`/api/v1/projects/${projectId}/autoscaling`),
  get: (environmentId: string) =>
    apiFetch<Autoscaling>(`/api/v1/environments/${environmentId}/autoscaling`),
  update: (environmentId: string, input: UpdateAutoscalingInput) =>
    apiFetch<Autoscaling>(`/api/v1/environments/${environmentId}/autoscaling`, {
      method: "PUT",
      body: input,
    }),
  disable: (environmentId: string) =>
    apiFetch<Autoscaling>(`/api/v1/environments/${environmentId}/autoscaling`, {
      method: "DELETE",
    }),
  events: (environmentId: string) =>
    apiFetch<ScalingEvent[]>(`/api/v1/environments/${environmentId}/autoscaling/events`),
};
