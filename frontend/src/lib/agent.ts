import type { AgentAction, AgentActionStatus, RiskLevel } from "./api/agent";

export const STATUS_LABELS: Record<AgentActionStatus, string> = {
  PROPOSED: "Proposed",
  AWAITING_APPROVAL: "Awaiting approval",
  APPROVED: "Approved",
  RUNNING: "Running",
  SUCCEEDED: "Done",
  FAILED: "Failed",
  REJECTED: "Not run",
  EXPIRED: "Expired",
};

export const RISK_LABELS: Record<RiskLevel, string> = {
  LOW: "Low risk",
  MEDIUM: "Medium risk",
  HIGH: "High risk",
};

/**
 * How the UI presents an action: a "suggestion" is a change nobody has approved yet; a "lookup"
 * only read data; a "change" was approved and ran (or failed, or was turned down).
 */
export function actionStage(
  action: Pick<AgentAction, "mutates" | "status">,
): "suggestion" | "lookup" | "change" {
  if (!action.mutates) {
    return "lookup";
  }
  return action.status === "AWAITING_APPROVAL" || action.status === "PROPOSED"
    ? "suggestion"
    : "change";
}
