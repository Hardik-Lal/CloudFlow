import { apiFetch } from "./client";

/** Who chose the tool: the language model, keyword rules, or nobody (AI service unavailable). */
export type PlannerMode = "LLM" | "RULES" | "NONE";

export type AgentActionStatus =
  | "PROPOSED"
  | "AWAITING_APPROVAL"
  | "APPROVED"
  | "RUNNING"
  | "SUCCEEDED"
  | "FAILED"
  | "REJECTED"
  | "EXPIRED";

export type RiskLevel = "LOW" | "MEDIUM" | "HIGH";

export interface AgentApproval {
  requiredPermission: string;
  status: "PENDING" | "APPROVED" | "REJECTED" | "EXPIRED";
  expiresAt: string;
  requestedBy: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
}

export interface AgentAction {
  id: string;
  sessionId: string;
  projectId: string;
  tool: string;
  toolLabel: string;
  /** True for deploy/restart/rollback: these always wait for approval. */
  mutates: boolean;
  environmentId: string | null;
  environmentType: string | null;
  arguments: Record<string, string>;
  status: AgentActionStatus;
  risk: RiskLevel;
  plannerMode: Exclude<PlannerMode, "NONE">;
  requestedBy: string | null;
  resultSummary: string | null;
  result: Record<string, unknown> | null;
  deploymentId: string | null;
  correlationId: string;
  createdAt: string;
  completedAt: string | null;
  approval: AgentApproval | null;
  canApprove: boolean;
}

export interface AgentMessage {
  id: string;
  role: "USER" | "AGENT";
  content: string;
  actionId: string | null;
  createdAt: string;
}

export interface AgentSession {
  id: string;
  projectId: string;
  title: string | null;
  createdAt: string;
  updatedAt: string;
  messages: AgentMessage[];
  actions: AgentAction[];
}

export interface AgentTurn {
  userMessage: AgentMessage;
  agentMessage: AgentMessage;
  action: AgentAction | null;
  plannerMode: PlannerMode;
}

export const agentApi = {
  sessions: (projectId: string) =>
    apiFetch<AgentSession[]>(`/api/v1/projects/${projectId}/agent/sessions`),
  createSession: (projectId: string) =>
    apiFetch<AgentSession>(`/api/v1/projects/${projectId}/agent/sessions`, { method: "POST" }),
  session: (sessionId: string) => apiFetch<AgentSession>(`/api/v1/agent/sessions/${sessionId}`),
  send: (sessionId: string, content: string, clientMessageId: string, environmentId?: string) =>
    apiFetch<AgentTurn>(`/api/v1/agent/sessions/${sessionId}/messages`, {
      method: "POST",
      body: { content, clientMessageId, environmentId },
    }),
  approvals: (projectId: string) =>
    apiFetch<AgentAction[]>(`/api/v1/projects/${projectId}/agent/approvals`),
  approve: (actionId: string) =>
    apiFetch<AgentAction>(`/api/v1/agent/actions/${actionId}/approve`, { method: "POST" }),
  reject: (actionId: string) =>
    apiFetch<AgentAction>(`/api/v1/agent/actions/${actionId}/reject`, { method: "POST" }),
};
