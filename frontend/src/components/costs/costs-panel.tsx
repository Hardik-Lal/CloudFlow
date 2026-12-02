"use client";

import { CheckIcon, InfoIcon, RefreshCwIcon, SparklesIcon, XIcon } from "lucide-react";
import { toast } from "sonner";
import { TimeSeriesChart } from "@/components/charts/time-series-chart";
import { StatTile } from "@/components/monitoring/stat-tile";
import { QueryState } from "@/components/query-state";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { useProjectCosts, useRecalculateCosts, useRecommendationAction } from "@/hooks/use-costs";
import type { CostRecommendation, ProjectCosts } from "@/lib/api/costs";
import { errorMessage } from "@/lib/api/errors";
import type { Project } from "@/lib/api/types";
import { formatRelativeTime } from "@/lib/format";
import { formatMoney, formatSavings, RECOMMENDATION_LABELS } from "@/lib/rollouts";

/** Modeled monthly costs and evidence-based savings advice; nothing changes without a person. */
export function CostsPanel({ project }: { project: Project }) {
  const costs = useProjectCosts(project.id);
  return (
    <QueryState isPending={costs.isPending} error={costs.error} skeletonClassName="h-64">
      {() => costs.data && <CostsView costs={costs.data} project={project} />}
    </QueryState>
  );
}

function CostsView({ costs, project }: { costs: ProjectCosts; project: Project }) {
  const recalculate = useRecalculateCosts(project.id);
  const open = costs.recommendations.filter((r) => r.status === "OPEN");
  const reviewed = costs.recommendations.filter((r) => r.status !== "OPEN");
  const potential = open.reduce((sum, r) => sum + r.savingsHigh, 0);

  return (
    <div className="space-y-6">
      <Alert>
        <InfoIcon />
        <AlertDescription>{costs.estimateNotice}</AlertDescription>
      </Alert>
      <div className="grid gap-4 sm:grid-cols-3">
        <StatTile
          label="Estimated monthly cost"
          value={formatMoney(costs.totalMonthly, costs.currency)}
          detail={
            costs.calculatedAt
              ? `calculated ${formatRelativeTime(costs.calculatedAt)}`
              : "not calculated yet"
          }
        />
        <StatTile label="Open recommendations" value={open.length} />
        <StatTile
          label="Potential savings"
          value={formatMoney(potential, costs.currency)}
          detail="per month, upper estimate"
        />
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center justify-between gap-2 text-base">
            Cost by environment
            <Button
              size="sm"
              variant="outline"
              disabled={recalculate.isPending}
              onClick={() =>
                recalculate.mutate(undefined, {
                  onSuccess: () => toast.success("Recalculated"),
                  onError: (e) => toast.error(errorMessage(e)),
                })
              }
            >
              <RefreshCwIcon className={recalculate.isPending ? "animate-spin" : undefined} />
              Recalculate
            </Button>
          </CardTitle>
          <CardDescription>
            Reserved capacity × catalog price × {costs.hoursPerMonth} h. Only running environments
            and previews are counted.
          </CardDescription>
        </CardHeader>
        <CardContent>
          {costs.items.length === 0 ? (
            <p className="text-sm text-muted-foreground">Nothing is running, so nothing costs.</p>
          ) : (
            <table className="w-full text-sm">
              <thead className="text-left text-xs text-muted-foreground">
                <tr>
                  <th className="py-1 font-normal">Workload</th>
                  <th className="font-normal">Capacity</th>
                  <th className="text-right font-normal">CPU</th>
                  <th className="text-right font-normal">Memory</th>
                  <th className="text-right font-normal">Storage</th>
                  <th className="text-right font-normal">Total / month</th>
                </tr>
              </thead>
              <tbody className="tabular-nums">
                {costs.items.map((item) => (
                  <tr key={item.environmentId ?? item.previewId} className="border-t align-top">
                    <td className="py-1.5">
                      {item.label}
                      {item.assumptions.length > 0 && (
                        <div className="text-xs text-muted-foreground">
                          {item.assumptions.join(" · ")}
                        </div>
                      )}
                    </td>
                    <td className="text-xs">
                      {item.replicas} × {item.vcpu} vCPU, {item.memoryMb} MB
                    </td>
                    <td className="text-right">{item.cpuCost.toFixed(2)}</td>
                    <td className="text-right">{item.memoryCost.toFixed(2)}</td>
                    <td className="text-right">{item.storageCost.toFixed(2)}</td>
                    <td className="text-right font-medium">
                      {formatMoney(item.total, costs.currency)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </CardContent>
      </Card>

      <div className="grid gap-6 lg:grid-cols-3">
        <div className="space-y-4 lg:col-span-2">
          <h3 className="text-sm font-medium">Recommendations</h3>
          {open.length === 0 && (
            <p className="text-sm text-muted-foreground">
              No open recommendations. Right-sizing advice appears after at least a day of usage
              data.
            </p>
          )}
          {open.map((r) => (
            <RecommendationCard key={r.id} recommendation={r} projectId={project.id} />
          ))}
          {reviewed.length > 0 && (
            <details className="text-sm">
              <summary className="cursor-pointer text-muted-foreground">
                Reviewed and resolved ({reviewed.length})
              </summary>
              <div className="mt-3 grid gap-3">
                {reviewed.map((r) => (
                  <RecommendationCard key={r.id} recommendation={r} projectId={project.id} />
                ))}
              </div>
            </details>
          )}
        </div>
        <div className="space-y-6">
          <Card>
            <CardHeader>
              <CardTitle className="text-base">Assumptions and prices</CardTitle>
            </CardHeader>
            <CardContent className="grid gap-3 text-sm">
              <ul className="list-disc space-y-1 pl-5 text-muted-foreground">
                {costs.assumptions.map((a) => (
                  <li key={a}>{a}</li>
                ))}
              </ul>
              <table className="w-full text-xs">
                <tbody>
                  {costs.rates.map((rate) => (
                    <tr key={rate.id} className="border-t">
                      <td className="py-1">{rate.resourceType}</td>
                      <td className="tabular-nums">
                        {rate.rate} {rate.currency}/{rate.unit}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {costs.rates[0] && (
                <p className="text-xs text-muted-foreground">
                  {costs.rates[0].provider} {costs.rates[0].region}, from{" "}
                  {costs.rates[0].effectiveFrom}. {costs.rates[0].source}
                </p>
              )}
            </CardContent>
          </Card>
        </div>
      </div>

      {costs.trends.some((t) => t.cpuPercentOfCore.length > 1) && (
        <div className="grid gap-6 lg:grid-cols-2">
          {costs.trends.map((trend) => (
            <Card key={trend.environmentId}>
              <CardHeader>
                <CardTitle className="text-base">
                  {trend.label}: usage vs. allocation (24 h)
                </CardTitle>
                <CardDescription>
                  Allocated {trend.allocatedVcpu} vCPU ({trend.allocatedVcpu * 100}% of a core) and{" "}
                  {trend.allocatedMemoryMb} MB
                </CardDescription>
              </CardHeader>
              <CardContent className="grid gap-4">
                <TimeSeriesChart
                  label={`${trend.label} CPU, percent of one core`}
                  points={trend.cpuPercentOfCore.map((p) => ({
                    time: Date.parse(p.time),
                    value: p.value,
                  }))}
                  formatValue={(v) => `${v.toFixed(1)}%`}
                  maxValue={trend.allocatedVcpu * 100}
                  height={120}
                />
                <TimeSeriesChart
                  label={`${trend.label} memory, MB`}
                  points={trend.memoryMb.map((p) => ({ time: Date.parse(p.time), value: p.value }))}
                  formatValue={(v) => `${Math.round(v)} MB`}
                  maxValue={trend.allocatedMemoryMb}
                  height={120}
                />
              </CardContent>
            </Card>
          ))}
        </div>
      )}
    </div>
  );
}

const EVIDENCE_HIDDEN = new Set(["windowStart", "windowEnd", "formula", "guardrail"]);

function RecommendationCard({
  recommendation: r,
  projectId,
}: {
  recommendation: CostRecommendation;
  projectId: string;
}) {
  const act = useRecommendationAction(projectId);

  function run(action: "ACCEPT" | "DISMISS" | "EXPLAIN") {
    act.mutate(
      { id: r.id, action },
      {
        onSuccess: () =>
          action !== "EXPLAIN" &&
          toast.success(
            action === "ACCEPT"
              ? r.type === "PREVIEW_CLEANUP"
                ? "Accepted: the preview is being removed"
                : "Accepted: change the limit in the environment's Configuration"
              : "Dismissed",
          ),
        onError: (e) => toast.error(errorMessage(e)),
      },
    );
  }

  const evidence = Object.entries(r.evidence).filter(
    ([key, value]) => !EVIDENCE_HIDDEN.has(key) && value !== null && typeof value !== "object",
  );

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex flex-wrap items-center gap-2 text-base">
          {r.title}
          <Badge variant="outline">{RECOMMENDATION_LABELS[r.type]}</Badge>
          {r.status !== "OPEN" && <Badge variant="secondary">{r.status.toLowerCase()}</Badge>}
        </CardTitle>
        <CardDescription>
          Saves about {formatSavings(r.savingsLow, r.savingsHigh, r.currency)} (estimate)
          {r.reviewedBy &&
            ` · ${r.status.toLowerCase()} by ${r.reviewedBy} ${formatRelativeTime(r.reviewedAt)}`}
        </CardDescription>
      </CardHeader>
      <CardContent className="grid gap-3 text-sm">
        <p>{r.summary}</p>
        {typeof r.evidence.guardrail === "string" && (
          <p className="text-xs text-amber-700 dark:text-amber-400">
            Check first: {r.evidence.guardrail}
          </p>
        )}
        <details className="text-xs">
          <summary className="cursor-pointer text-muted-foreground">Evidence</summary>
          <dl className="mt-2 grid grid-cols-[auto_1fr] gap-x-3 gap-y-0.5">
            {evidence.map(([key, value]) => (
              <div key={key} className="contents">
                <dt className="text-muted-foreground">{key}</dt>
                <dd className="tabular-nums">{String(value)}</dd>
              </div>
            ))}
          </dl>
          {typeof r.evidence.formula === "string" && (
            <p className="mt-2 font-mono">{r.evidence.formula}</p>
          )}
        </details>
        {r.explanation && (
          <div className="rounded-md border bg-muted/30 p-3">
            <p>{r.explanation}</p>
            <p className="mt-1 text-xs text-muted-foreground">
              Explained by {r.explanationMode === "LLM" ? "the AI model" : "rules (no AI key)"}
            </p>
          </div>
        )}
        <div className="flex flex-wrap gap-2">
          {!r.explanation && (
            <Button
              size="sm"
              variant="outline"
              disabled={act.isPending}
              onClick={() => run("EXPLAIN")}
            >
              <SparklesIcon />
              Explain
            </Button>
          )}
          {r.status === "OPEN" && (
            <>
              <Button size="sm" disabled={act.isPending} onClick={() => run("ACCEPT")}>
                <CheckIcon />
                Accept
              </Button>
              <Button
                size="sm"
                variant="outline"
                disabled={act.isPending}
                onClick={() => run("DISMISS")}
              >
                <XIcon />
                Dismiss
              </Button>
            </>
          )}
        </div>
      </CardContent>
    </Card>
  );
}
