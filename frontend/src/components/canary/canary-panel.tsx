"use client";

import { PauseIcon, PlayIcon, RocketIcon, UndoIcon } from "lucide-react";
import { useState, type FormEvent } from "react";
import { toast } from "sonner";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { QueryState } from "@/components/query-state";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { useCanaryAction, useEnvironmentCanaries, useStartCanary } from "@/hooks/use-canary";
import { ACTIVE_ROLLOUT_STATUSES, type CanaryRollout, type CanaryStage } from "@/lib/api/canary";
import { errorMessage } from "@/lib/api/errors";
import type { Environment } from "@/lib/api/types";
import { shortSha } from "@/lib/deployments";
import { formatRelativeTime } from "@/lib/format";
import {
  currentStage,
  metric,
  observationProgress,
  parseVariables,
  ROLLOUT_STATUS_LABELS,
} from "@/lib/rollouts";
import { cn } from "@/lib/utils";

/**
 * Canary rollouts: the new version gets a growing share of real traffic (10 → 50 → 100 %) and is
 * promoted only while its measured error rate, latency and CPU stay inside the limits.
 */
export function CanaryPanel({
  environment,
  canDeploy,
}: {
  environment: Environment;
  canDeploy: boolean;
}) {
  const rollouts = useEnvironmentCanaries(environment.id);
  return (
    <QueryState isPending={rollouts.isPending} error={rollouts.error} skeletonClassName="h-48">
      {() => {
        const list = rollouts.data ?? [];
        const active = list.find((r) => ACTIVE_ROLLOUT_STATUSES.includes(r.status));
        const history = list.filter((r) => r !== active);
        return (
          <div className="grid gap-6 lg:grid-cols-3">
            <div className="space-y-6 lg:col-span-2">
              {active ? (
                <RolloutCard
                  rollout={active}
                  environmentId={environment.id}
                  canDeploy={canDeploy}
                />
              ) : (
                <Card>
                  <CardContent className="py-6 text-sm text-muted-foreground">
                    No canary rollout is running. A canary needs a successful deployment to compare
                    against.
                  </CardContent>
                </Card>
              )}
              {history.length > 0 && (
                <Card>
                  <CardHeader>
                    <CardTitle className="text-base">Earlier rollouts</CardTitle>
                  </CardHeader>
                  <CardContent className="grid gap-4">
                    {history.map((rollout) => (
                      <RolloutSummary key={rollout.id} rollout={rollout} />
                    ))}
                  </CardContent>
                </Card>
              )}
            </div>
            <div className="space-y-6">
              {canDeploy && !active && <StartCanaryCard environmentId={environment.id} />}
              <Card>
                <CardHeader>
                  <CardTitle className="text-base">How decisions are made</CardTitle>
                </CardHeader>
                <CardContent>
                  <ul className="list-disc space-y-1 pl-5 text-sm text-muted-foreground">
                    <li>Each stage observes the canary for the full window before promoting.</li>
                    <li>Too many errors, slow responses or high CPU abort and roll back.</li>
                    <li>Too little traffic or missing metrics pause it; nothing is guessed.</li>
                    <li>The stable version keeps serving until the canary reaches 100 %.</li>
                  </ul>
                </CardContent>
              </Card>
            </div>
          </div>
        );
      }}
    </QueryState>
  );
}

function statusVariant(rollout: CanaryRollout): "secondary" | "destructive" | "outline" {
  if (rollout.status === "FAILED" || rollout.status === "ROLLED_BACK") {
    return "destructive";
  }
  return rollout.status === "SUCCEEDED" ? "secondary" : "outline";
}

function RolloutCard({
  rollout,
  environmentId,
  canDeploy,
}: {
  rollout: CanaryRollout;
  environmentId: string;
  canDeploy: boolean;
}) {
  const act = useCanaryAction(environmentId);
  const stage = currentStage(rollout);
  const progress = observationProgress(rollout);

  function run(action: "pause" | "resume" | "rollback") {
    act.mutate(
      { id: rollout.id, action },
      {
        onSuccess: () =>
          toast.success(
            action === "rollback" ? "Rolling back" : action === "pause" ? "Paused" : "Resumed",
          ),
        onError: (e) => toast.error(errorMessage(e)),
      },
    );
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex flex-wrap items-center gap-2">
          Canary {shortSha(rollout.canaryCommitSha)}
          <Badge variant={statusVariant(rollout)}>{ROLLOUT_STATUS_LABELS[rollout.status]}</Badge>
          {rollout.syntheticTraffic && <Badge variant="outline">synthetic traffic</Badge>}
        </CardTitle>
        <CardDescription>
          Stable {shortSha(rollout.stableCommitSha)} · started{" "}
          {formatRelativeTime(rollout.startedAt)}
          {rollout.startedBy && ` by ${rollout.startedBy}`}
          {rollout.extraVariableKeys.length > 0 &&
            ` · canary-only variables: ${rollout.extraVariableKeys.join(", ")}`}
        </CardDescription>
      </CardHeader>
      <CardContent className="grid gap-5">
        <TrafficBar canaryWeight={rollout.canaryWeight} />
        <StageTrack rollout={rollout} />
        {stage && (
          <div className="grid gap-2">
            <div className="flex justify-between text-xs text-muted-foreground">
              <span>
                Stage {stage.stageNumber}: observing {rollout.policy.observationSeconds}s
              </span>
              <span>{Math.round(progress)}%</span>
            </div>
            <div className="h-1.5 rounded-full bg-muted">
              <div
                className="h-full rounded-full bg-primary transition-all"
                style={{ width: `${progress}%` }}
              />
            </div>
            {stage.decisionReason && (
              <p className="text-sm text-muted-foreground">{stage.decisionReason}</p>
            )}
          </div>
        )}
        <MetricsGrid rollout={rollout} stage={stage} />
        {rollout.routeUrl && (
          <p className="text-xs text-muted-foreground">
            Traffic is split at{" "}
            <a href={rollout.routeUrl} target="_blank" rel="noreferrer" className="underline">
              {rollout.routeUrl}
            </a>
          </p>
        )}
        {canDeploy && (
          <div className="flex flex-wrap gap-2">
            {rollout.status === "PAUSED" ? (
              <Button size="sm" disabled={act.isPending} onClick={() => run("resume")}>
                <PlayIcon />
                Resume
              </Button>
            ) : (
              <Button
                size="sm"
                variant="outline"
                disabled={act.isPending}
                onClick={() => run("pause")}
              >
                <PauseIcon />
                Pause
              </Button>
            )}
            <ConfirmDialog
              trigger={
                <Button size="sm" variant="outline" disabled={act.isPending}>
                  <UndoIcon />
                  Roll back now
                </Button>
              }
              title="Roll back the canary?"
              description="All traffic returns to the stable version and the canary is removed."
              confirmLabel="Roll back"
              onConfirm={() => run("rollback")}
            />
          </div>
        )}
      </CardContent>
    </Card>
  );
}

function TrafficBar({ canaryWeight }: { canaryWeight: number }) {
  return (
    <div className="grid gap-1">
      <div className="flex h-6 overflow-hidden rounded-md border text-xs font-medium">
        <div
          className="flex items-center justify-center bg-muted transition-all"
          style={{ width: `${100 - canaryWeight}%` }}
        >
          {100 - canaryWeight > 8 && `stable ${100 - canaryWeight}%`}
        </div>
        <div
          className="flex items-center justify-center bg-amber-500 text-white transition-all"
          style={{ width: `${canaryWeight}%` }}
        >
          {canaryWeight > 8 && `canary ${canaryWeight}%`}
        </div>
      </div>
    </div>
  );
}

function StageTrack({ rollout }: { rollout: CanaryRollout }) {
  return (
    <ol className="flex flex-wrap gap-2 text-xs">
      {rollout.stageWeights.map((weight, index) => {
        const number = index + 1;
        const stage = rollout.stages.find((s) => s.stageNumber === number);
        return (
          <li
            key={number}
            className={cn(
              "rounded-md border px-2 py-1",
              number === rollout.currentStage && "border-primary font-medium",
              stage?.decision === "PROMOTED" || stage?.decision === "COMPLETED"
                ? "bg-emerald-600/10"
                : stage?.decision === "ABORTED"
                  ? "bg-destructive/10"
                  : undefined,
            )}
          >
            {number}. {weight}% {stage ? `· ${stage.decision.toLowerCase()}` : ""}
          </li>
        );
      })}
    </ol>
  );
}

function MetricsGrid({ rollout, stage }: { rollout: CanaryRollout; stage?: CanaryStage }) {
  const p = rollout.policy;
  const rows: [string, number | null, number | null, string][] = [
    [
      "Requests",
      metric(stage, "canaryRequests"),
      metric(stage, "stableRequests"),
      `≥ ${p.minRequests}`,
    ],
    [
      "Error rate %",
      metric(stage, "canaryErrorRatePercent"),
      metric(stage, "stableErrorRatePercent"),
      `≤ ${p.maxErrorRatePercent}`,
    ],
    [
      "P95 latency ms",
      metric(stage, "canaryP95Ms"),
      metric(stage, "stableP95Ms"),
      `≤ ${p.maxP95LatencyMs} and ≤ ${p.latencyRatio}× stable`,
    ],
    ["CPU % of limit", metric(stage, "canaryCpuPercentOfLimit"), null, `≤ ${p.maxCpuPercent}`],
  ];
  return (
    <table className="w-full text-sm">
      <thead className="text-left text-xs text-muted-foreground">
        <tr>
          <th className="py-1 font-normal">Measured (this stage)</th>
          <th className="font-normal">Canary</th>
          <th className="font-normal">Stable</th>
          <th className="font-normal">Limit</th>
        </tr>
      </thead>
      <tbody className="tabular-nums">
        {rows.map(([name, canary, stable, limit]) => (
          <tr key={name} className="border-t">
            <td className="py-1">{name}</td>
            <td>{canary ?? "—"}</td>
            <td>{stable ?? "—"}</td>
            <td className="text-xs text-muted-foreground">{limit}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function RolloutSummary({ rollout }: { rollout: CanaryRollout }) {
  const last = rollout.stages.at(-1);
  return (
    <div className="grid gap-1 border-b pb-3 text-sm last:border-0 last:pb-0">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium">Canary {shortSha(rollout.canaryCommitSha)}</span>
        <Badge variant={statusVariant(rollout)}>{ROLLOUT_STATUS_LABELS[rollout.status]}</Badge>
        <span className="text-xs text-muted-foreground">
          {formatRelativeTime(rollout.completedAt ?? rollout.startedAt)}
          {rollout.decidedBy && ` · ${rollout.decidedBy}`}
        </span>
      </div>
      {(rollout.failureReason ?? last?.decisionReason) && (
        <p className="text-muted-foreground">{rollout.failureReason ?? last?.decisionReason}</p>
      )}
      {typeof last?.metrics?.canaryLogTail === "string" && last.metrics.canaryLogTail && (
        <details className="text-xs">
          <summary className="cursor-pointer text-muted-foreground">Canary log tail</summary>
          <pre className="mt-1 max-h-40 overflow-auto rounded bg-muted p-2 font-mono whitespace-pre-wrap">
            {last.metrics.canaryLogTail}
          </pre>
        </details>
      )}
    </div>
  );
}

function StartCanaryCard({ environmentId }: { environmentId: string }) {
  const start = useStartCanary(environmentId);
  const [commit, setCommit] = useState("");
  const [stages, setStages] = useState("10,50,100");
  const [observation, setObservation] = useState("60");
  const [variables, setVariables] = useState("");
  const [synthetic, setSynthetic] = useState(true);

  function submit(event: FormEvent) {
    event.preventDefault();
    const parsed = parseVariables(variables);
    if (parsed.error) {
      toast.error(parsed.error);
      return;
    }
    const weights = stages
      .split(",")
      .map((s) => Number.parseInt(s.trim(), 10))
      .filter((n) => Number.isInteger(n));
    start.mutate(
      {
        commitSha: commit.trim() || undefined,
        stages: weights.length > 0 ? weights : undefined,
        observationSeconds: Number.parseInt(observation, 10) || undefined,
        extraVariables: Object.keys(parsed.values).length > 0 ? parsed.values : undefined,
        syntheticTraffic: synthetic,
      },
      {
        onSuccess: () => toast.success("Canary started: building the new version"),
        onError: (e) => toast.error(errorMessage(e)),
      },
    );
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-base">
          <RocketIcon className="size-4" />
          Start a canary
        </CardTitle>
        <CardDescription>
          Deploys the branch head (or a commit) next to the stable version.
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={submit} className="grid gap-3">
          <div className="grid gap-1">
            <Label htmlFor="canary-commit">Commit (optional)</Label>
            <Input
              id="canary-commit"
              placeholder="latest commit of the branch"
              value={commit}
              onChange={(e) => setCommit(e.target.value)}
            />
          </div>
          <div className="grid grid-cols-2 gap-2">
            <div className="grid gap-1">
              <Label htmlFor="canary-stages">Stages (%)</Label>
              <Input
                id="canary-stages"
                value={stages}
                onChange={(e) => setStages(e.target.value)}
              />
            </div>
            <div className="grid gap-1">
              <Label htmlFor="canary-observation">Observe (s)</Label>
              <Input
                id="canary-observation"
                inputMode="numeric"
                value={observation}
                onChange={(e) => setObservation(e.target.value)}
              />
            </div>
          </div>
          <div className="grid gap-1">
            <Label htmlFor="canary-variables">Canary-only variables (optional)</Label>
            <Textarea
              id="canary-variables"
              rows={2}
              placeholder="FAIL_RATE=0.3"
              value={variables}
              onChange={(e) => setVariables(e.target.value)}
            />
          </div>
          <Label className="flex items-center gap-2 font-normal">
            <Checkbox
              checked={synthetic}
              onCheckedChange={(value) => setSynthetic(value === true)}
            />
            Generate demo traffic (for environments without real users)
          </Label>
          <Button type="submit" disabled={start.isPending}>
            Start canary
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
