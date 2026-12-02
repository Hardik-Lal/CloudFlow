import type { CanaryRollout, CanaryStage, RolloutStatus } from "@/lib/api/canary";
import type { PreviewStatus } from "@/lib/api/previews";
import type { RecommendationType } from "@/lib/api/costs";

export const PREVIEW_STATUS_LABELS: Record<PreviewStatus, string> = {
  QUEUED: "Queued",
  BUILDING: "Building",
  DEPLOYING: "Deploying",
  READY: "Ready",
  FAILED: "Failed",
  CLEANING: "Cleaning up",
  DELETED: "Removed",
};

export const ROLLOUT_STATUS_LABELS: Record<RolloutStatus, string> = {
  STARTING: "Starting",
  PROGRESSING: "Progressing",
  PAUSED: "Paused",
  SUCCEEDED: "Promoted",
  FAILED: "Failed",
  ROLLED_BACK: "Rolled back",
};

export const RECOMMENDATION_LABELS: Record<RecommendationType, string> = {
  CPU_RIGHTSIZE: "CPU right-sizing",
  MEMORY_RIGHTSIZE: "Memory right-sizing",
  PREVIEW_CLEANUP: "Idle preview",
  REPLICA_REVIEW: "Replica review",
};

/** "12.34 USD"; amounts are modeled estimates, so two decimals is enough precision. */
export function formatMoney(amount: number | null | undefined, currency = "USD"): string {
  if (amount === null || amount === undefined || Number.isNaN(amount)) {
    return "—";
  }
  return `${amount.toFixed(2)} ${currency}`;
}

export function formatSavings(low: number, high: number, currency: string): string {
  return low === high
    ? `${formatMoney(high, currency)}/mo`
    : `${low.toFixed(2)}–${high.toFixed(2)} ${currency}/mo`;
}

/** The stage being observed now (or the last one when the rollout has finished). */
export function currentStage(rollout: CanaryRollout): CanaryStage | undefined {
  return (
    rollout.stages.find((stage) => stage.stageNumber === rollout.currentStage) ??
    rollout.stages.at(-1)
  );
}

/** Share (0–100) of the observation window that has elapsed for the current stage. */
export function observationProgress(rollout: CanaryRollout, now = Date.now()): number {
  const stage = currentStage(rollout);
  if (!stage?.observationStartedAt || rollout.policy.observationSeconds <= 0) {
    return 0;
  }
  if (stage.observationEndedAt) {
    return 100;
  }
  const elapsed = (now - new Date(stage.observationStartedAt).getTime()) / 1000;
  return Math.max(0, Math.min(100, (elapsed / rollout.policy.observationSeconds) * 100));
}

/** A metric value from a stage's evidence map, as a number when it is one. */
export function metric(stage: CanaryStage | undefined, key: string): number | null {
  const value = stage?.metrics?.[key];
  return typeof value === "number" ? value : null;
}

/** Parses "FAIL_RATE=0.3" lines into a map; returns an error message for an invalid line. */
export function parseVariables(text: string): { values: Record<string, string>; error?: string } {
  const values: Record<string, string> = {};
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (line.length === 0) {
      continue;
    }
    const index = line.indexOf("=");
    const key = index > 0 ? line.slice(0, index).trim() : "";
    if (!/^[A-Z_][A-Z0-9_]*$/.test(key) || key.startsWith("CLOUDFLOW_")) {
      return { values, error: `"${line}" is not KEY=value with an upper-case key` };
    }
    values[key] = line.slice(index + 1).trim();
  }
  return { values };
}
