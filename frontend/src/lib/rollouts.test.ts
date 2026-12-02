import { describe, expect, it } from "vitest";
import type { CanaryRollout } from "@/lib/api/canary";
import { formatMoney, formatSavings, observationProgress, parseVariables } from "./rollouts";

function rollout(startedSecondsAgo: number | null, ended = false): CanaryRollout {
  const now = Date.parse("2026-12-03T10:00:00Z");
  return {
    currentStage: 1,
    policy: { observationSeconds: 60 } as CanaryRollout["policy"],
    stages: [
      {
        stageNumber: 1,
        stableWeight: 90,
        canaryWeight: 10,
        observationStartedAt:
          startedSecondsAgo === null
            ? null
            : new Date(now - startedSecondsAgo * 1000).toISOString(),
        observationEndedAt: ended ? new Date(now).toISOString() : null,
        metrics: null,
        decision: "OBSERVING",
        decisionReason: null,
        decidedBy: null,
      },
    ],
  } as unknown as CanaryRollout;
}

describe("observationProgress", () => {
  const now = Date.parse("2026-12-03T10:00:00Z");
  it("is 0 before observation starts", () => {
    expect(observationProgress(rollout(null), now)).toBe(0);
  });
  it("is the elapsed share of the window", () => {
    expect(observationProgress(rollout(30), now)).toBe(50);
  });
  it("is capped at 100", () => {
    expect(observationProgress(rollout(600), now)).toBe(100);
    expect(observationProgress(rollout(1, true), now)).toBe(100);
  });
});

describe("parseVariables", () => {
  it("parses KEY=value lines and ignores blank ones", () => {
    expect(parseVariables("FAIL_RATE=0.3\n\nSLOW_MS = 200").values).toEqual({
      FAIL_RATE: "0.3",
      SLOW_MS: "200",
    });
  });
  it("rejects lower-case and reserved keys", () => {
    expect(parseVariables("fail=1").error).toBeDefined();
    expect(parseVariables("CLOUDFLOW_X=1").error).toBeDefined();
    expect(parseVariables("NOEQUALS").error).toBeDefined();
  });
});

describe("money", () => {
  it("formats amounts and ranges", () => {
    expect(formatMoney(3.456)).toBe("3.46 USD");
    expect(formatMoney(null)).toBe("—");
    expect(formatSavings(1, 2.5, "USD")).toBe("1.00–2.50 USD/mo");
    expect(formatSavings(2, 2, "USD")).toBe("2.00 USD/mo");
  });
});
