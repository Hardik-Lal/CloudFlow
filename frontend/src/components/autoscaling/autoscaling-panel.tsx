"use client";

import { InfoIcon, TriangleAlertIcon } from "lucide-react";
import { useState, type FormEvent } from "react";
import { toast } from "sonner";
import { TimeSeriesChart } from "@/components/charts/time-series-chart";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { StatTile } from "@/components/monitoring/stat-tile";
import { QueryState } from "@/components/query-state";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  useAutoscaling,
  useDisableAutoscaling,
  useScalingEvents,
  useUpdateAutoscaling,
} from "@/hooks/use-autoscaling";
import type { Autoscaling, ScalingEvent } from "@/lib/api/autoscaling";
import { errorMessage } from "@/lib/api/errors";
import { formatDateTime, formatRelativeTime } from "@/lib/format";

const SYNC_LABELS = {
  PENDING: "Pending",
  APPLIED: "Applied",
  WAITING: "Waiting for a deployment",
  ERROR: "Error",
  DISABLED: "Disabled",
} as const;

/** Kubernetes Horizontal Pod Autoscaler for one environment: policy, live state and history. */
export function AutoscalingPanel({
  environmentId,
  canDeploy,
}: {
  environmentId: string;
  canDeploy: boolean;
}) {
  const autoscaling = useAutoscaling(environmentId);
  return (
    <QueryState
      isPending={autoscaling.isPending}
      error={autoscaling.error}
      skeletonClassName="h-48"
    >
      {() =>
        autoscaling.data && (
          <AutoscalingView
            autoscaling={autoscaling.data}
            environmentId={environmentId}
            canDeploy={canDeploy}
          />
        )
      }
    </QueryState>
  );
}

function AutoscalingView({
  autoscaling,
  environmentId,
  canDeploy,
}: {
  autoscaling: Autoscaling;
  environmentId: string;
  canDeploy: boolean;
}) {
  if (!autoscaling.available) {
    return (
      <Alert>
        <InfoIcon />
        <AlertTitle>Autoscaling is not available for this environment</AlertTitle>
        <AlertDescription>{autoscaling.unavailableReason}</AlertDescription>
      </Alert>
    );
  }
  return (
    <div className="grid gap-6 lg:grid-cols-3">
      <div className="space-y-6 lg:col-span-2">
        {autoscaling.enabled && <LiveState autoscaling={autoscaling} />}
        <HistoryCard environmentId={environmentId} />
      </div>
      <div className="space-y-6">
        <PolicyCard autoscaling={autoscaling} environmentId={environmentId} canEdit={canDeploy} />
      </div>
    </div>
  );
}

function LiveState({ autoscaling }: { autoscaling: Autoscaling }) {
  return (
    <div className="space-y-4">
      {autoscaling.metricsAvailable === false && (
        <Alert>
          <TriangleAlertIcon />
          <AlertTitle>Kubernetes metrics are not available</AlertTitle>
          <AlertDescription>
            The HPA needs metrics-server for CPU readings; until it reports, replicas stay at the
            minimum.
          </AlertDescription>
        </Alert>
      )}
      {autoscaling.lastError && (
        <Alert variant={autoscaling.syncStatus === "ERROR" ? "destructive" : "default"}>
          <InfoIcon />
          <AlertTitle>{SYNC_LABELS[autoscaling.syncStatus ?? "PENDING"]}</AlertTitle>
          <AlertDescription>{autoscaling.lastError}</AlertDescription>
        </Alert>
      )}
      <div className="grid gap-4 sm:grid-cols-4">
        <StatTile label="Current replicas" value={autoscaling.currentReplicas ?? "—"} />
        <StatTile label="Desired replicas" value={autoscaling.desiredReplicas ?? "—"} />
        <StatTile
          label="CPU (of request)"
          value={autoscaling.currentCpuPercent === null ? "—" : `${autoscaling.currentCpuPercent}%`}
          detail={`target ${autoscaling.cpuTargetPercent}%`}
        />
        <StatTile
          label="Last scaled"
          value={<span className="text-base">{formatRelativeTime(autoscaling.lastScaleTime)}</span>}
          detail={autoscaling.workloadName ?? undefined}
        />
      </div>
    </div>
  );
}

function PolicyCard({
  autoscaling,
  environmentId,
  canEdit,
}: {
  autoscaling: Autoscaling;
  environmentId: string;
  canEdit: boolean;
}) {
  const update = useUpdateAutoscaling(environmentId);
  const disable = useDisableAutoscaling(environmentId);
  const [min, setMin] = useState(String(autoscaling.minReplicas ?? 1));
  const [max, setMax] = useState(String(autoscaling.maxReplicas ?? 3));
  const [cpu, setCpu] = useState(String(autoscaling.cpuTargetPercent ?? 70));
  const production = autoscaling.environmentType === "PRODUCTION";

  function submit(event: FormEvent) {
    event.preventDefault();
    const minReplicas = Number.parseInt(min, 10);
    const maxReplicas = Number.parseInt(max, 10);
    const cpuTargetPercent = Number.parseInt(cpu, 10);
    if (!(minReplicas >= 1 && maxReplicas >= minReplicas && maxReplicas <= 20)) {
      toast.error("Replicas: 1 ≤ minimum ≤ maximum ≤ 20");
      return;
    }
    if (!(cpuTargetPercent >= 10 && cpuTargetPercent <= 95)) {
      toast.error("CPU target must be between 10 and 95 %");
      return;
    }
    update.mutate(
      { minReplicas, maxReplicas, cpuTargetPercent },
      {
        onSuccess: (result) =>
          result.syncStatus === "APPLIED"
            ? toast.success("Autoscaling applied")
            : toast.info(result.lastError ?? "Saved; it applies with the next deployment"),
        onError: (e) => toast.error(errorMessage(e)),
      },
    );
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-base">
          Policy
          <Badge variant={autoscaling.enabled ? "secondary" : "outline"}>
            {autoscaling.enabled ? SYNC_LABELS[autoscaling.syncStatus ?? "PENDING"] : "Off"}
          </Badge>
        </CardTitle>
        <CardDescription>
          Kubernetes adds replicas when average CPU passes the target and removes them after a 60 s
          calm period.
          {production && " Production changes need Owner or Admin."}
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={submit} className="grid gap-3">
          <div className="grid grid-cols-3 gap-2">
            <div className="grid gap-1">
              <Label htmlFor="hpa-min">Min</Label>
              <Input
                id="hpa-min"
                inputMode="numeric"
                value={min}
                disabled={!canEdit}
                onChange={(e) => setMin(e.target.value)}
              />
            </div>
            <div className="grid gap-1">
              <Label htmlFor="hpa-max">Max</Label>
              <Input
                id="hpa-max"
                inputMode="numeric"
                value={max}
                disabled={!canEdit}
                onChange={(e) => setMax(e.target.value)}
              />
            </div>
            <div className="grid gap-1">
              <Label htmlFor="hpa-cpu">CPU %</Label>
              <Input
                id="hpa-cpu"
                inputMode="numeric"
                value={cpu}
                disabled={!canEdit}
                onChange={(e) => setCpu(e.target.value)}
              />
            </div>
          </div>
          {canEdit && (
            <div className="flex flex-wrap gap-2">
              <Button type="submit" disabled={update.isPending}>
                {autoscaling.enabled ? "Update" : "Enable autoscaling"}
              </Button>
              {autoscaling.enabled && (
                <ConfirmDialog
                  trigger={
                    <Button type="button" variant="outline" disabled={disable.isPending}>
                      Disable
                    </Button>
                  }
                  title="Disable autoscaling?"
                  description="The HPA is removed and the environment goes back to one replica."
                  confirmLabel="Disable"
                  onConfirm={() =>
                    disable.mutate(undefined, {
                      onSuccess: () => toast.success("Autoscaling disabled"),
                      onError: (e) => toast.error(errorMessage(e)),
                    })
                  }
                />
              )}
            </div>
          )}
        </form>
      </CardContent>
    </Card>
  );
}

function HistoryCard({ environmentId }: { environmentId: string }) {
  const events = useScalingEvents(environmentId);
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-base">Scaling history</CardTitle>
      </CardHeader>
      <CardContent className="grid gap-4">
        <QueryState isPending={events.isPending} error={events.error} skeletonClassName="h-32">
          {() => <History events={events.data ?? []} />}
        </QueryState>
      </CardContent>
    </Card>
  );
}

function History({ events }: { events: ScalingEvent[] }) {
  if (events.length === 0) {
    return <p className="text-sm text-muted-foreground">No scaling events yet.</p>;
  }
  const points = [...events]
    .reverse()
    .filter((e) => e.currentReplicas !== null || e.desiredReplicas !== null)
    .map((e) => ({
      time: new Date(e.observedAt).getTime(),
      value: e.currentReplicas ?? e.desiredReplicas,
    }));
  return (
    <>
      {points.length > 1 && (
        <TimeSeriesChart
          label="Replicas over time"
          points={points}
          formatValue={(v) => `${Math.round(v)}`}
          minTop={3}
        />
      )}
      <ul className="grid gap-2 text-sm">
        {events.slice(0, 20).map((event) => (
          <li
            key={event.id}
            className="flex flex-wrap items-baseline gap-2 border-b pb-2 last:border-0"
          >
            <Badge variant="outline">{event.source}</Badge>
            <span>{event.reason}</span>
            <span
              className="ml-auto text-xs text-muted-foreground"
              title={formatDateTime(event.observedAt)}
            >
              {formatRelativeTime(event.observedAt)}
            </span>
          </li>
        ))}
      </ul>
    </>
  );
}
