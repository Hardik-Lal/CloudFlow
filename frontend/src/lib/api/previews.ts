import { apiFetch } from "./client";

export type PreviewStatus =
  "QUEUED" | "BUILDING" | "DEPLOYING" | "READY" | "FAILED" | "CLEANING" | "DELETED";

export interface Preview {
  id: string;
  projectId: string;
  pullRequestNumber: number;
  pullRequestTitle: string | null;
  pullRequestUrl: string | null;
  authorLogin: string | null;
  branch: string;
  /** The commit requested (PR head); deployedCommitSha is what is running. */
  commitSha: string;
  deployedCommitSha: string | null;
  status: PreviewStatus;
  cleanupStatus: "NONE" | "PENDING" | "DONE" | "FAILED";
  target: "DOCKER" | "KUBERNETES";
  namespace: string | null;
  imageTag: string | null;
  /** Host-based URL on the CloudFlow router (null when the router is off). */
  url: string | null;
  /** Direct published port, a fallback that works without the router. */
  directUrl: string | null;
  errorSummary: string | null;
  logTail: string | null;
  triggerSource: "WEBHOOK" | "MANUAL";
  createdAt: string;
  updatedAt: string;
  lastActivityAt: string;
  expiresAt: string;
  readyAt: string | null;
  deletedAt: string | null;
}

export const previewsApi = {
  list: (projectId: string) => apiFetch<Preview[]>(`/api/v1/projects/${projectId}/previews`),
  create: (projectId: string, pullRequestNumber: number) =>
    apiFetch<Preview>(`/api/v1/projects/${projectId}/previews`, {
      method: "POST",
      body: { pullRequestNumber },
    }),
  redeploy: (previewId: string) =>
    apiFetch<Preview>(`/api/v1/previews/${previewId}/redeploy`, { method: "POST" }),
  cleanup: (previewId: string) =>
    apiFetch<Preview>(`/api/v1/previews/${previewId}/cleanup`, { method: "POST" }),
};
