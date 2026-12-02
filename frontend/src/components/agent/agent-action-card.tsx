"use client";

import { CheckIcon, ExternalLinkIcon, XIcon } from "lucide-react";
import Link from "next/link";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useDecideAgentAction } from "@/hooks/use-agent";
import type { AgentAction } from "@/lib/api/agent";
import { errorMessage } from "@/lib/api/errors";
import { formatRelativeTime } from "@/lib/format";
import { actionStage, RISK_LABELS, STATUS_LABELS } from "@/lib/agent";
import { cn } from "@/lib/utils";

/**
 * One tool call. The header says plainly whether it is a suggestion that has not run, a running
 * change, or a finished result, so AI proposals are never mistaken for completed work.
 */
export function AgentActionCard({
  action,
  projectId,
  compact = false,
}: {
  action: AgentAction;
  projectId: string;
  compact?: boolean;
}) {
  const decide = useDecideAgentAction(projectId);
  const stage = actionStage(action);
  const awaiting = action.status === "AWAITING_APPROVAL";

  function run(decision: "approve" | "reject") {
    decide.mutate(
      { id: action.id, decision },
      {
        onSuccess: (result) => {
          if (result.status === "FAILED") {
            toast.error(result.resultSummary ?? "The action failed");
          } else {
            toast.success(decision === "approve" ? "Approved" : "Cancelled");
          }
        },
        onError: (error) => toast.error(errorMessage(error)),
      },
    );
  }

  return (
    <div
      className={cn(
        "grid gap-2 rounded-lg border bg-background p-3 text-sm",
        stage === "suggestion" && "border-dashed border-amber-500",
        action.status === "FAILED" && "border-destructive",
      )}
    >
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant={stage === "suggestion" ? "outline" : "secondary"}>
          {stage === "suggestion"
            ? "Suggestion – not run yet"
            : stage === "lookup"
              ? "Lookup"
              : "Change"}
        </Badge>
        <span className="font-medium">{action.toolLabel}</span>
        {action.environmentType && (
          <span className="text-muted-foreground">
            · {action.environmentType.charAt(0) + action.environmentType.slice(1).toLowerCase()}
          </span>
        )}
        <Badge
          variant={
            action.status === "FAILED" || action.status === "REJECTED" ? "destructive" : "outline"
          }
        >
          {STATUS_LABELS[action.status]}
        </Badge>
        {action.mutates && (
          <Badge variant={action.risk === "HIGH" ? "destructive" : "outline"}>
            {RISK_LABELS[action.risk]}
          </Badge>
        )}
      </div>

      {Object.keys(action.arguments).length > 0 && (
        <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-0.5 font-mono text-xs">
          {Object.entries(action.arguments).map(([key, value]) => (
            <div key={key} className="contents">
              <dt className="text-muted-foreground">{key}</dt>
              <dd className="truncate">{value}</dd>
            </div>
          ))}
        </dl>
      )}

      {awaiting && action.approval && (
        <div className="text-xs text-muted-foreground">
          Needs {action.approval.requiredPermission.replaceAll("_", " ").toLowerCase()} · expires{" "}
          {formatRelativeTime(action.approval.expiresAt)}
        </div>
      )}

      {!compact && action.resultSummary && !awaiting && (
        <p className="whitespace-pre-wrap">{action.resultSummary}</p>
      )}
      {!compact && action.result && <ResultDetails result={action.result} />}

      {action.deploymentId && (
        <Link
          href={`/deployments/${action.deploymentId}`}
          className="inline-flex items-center gap-1 text-xs text-primary underline-offset-4 hover:underline"
        >
          Open deployment <ExternalLinkIcon className="size-3" />
        </Link>
      )}

      {awaiting && (
        <div className="flex flex-wrap gap-2">
          {action.canApprove && (
            <Button size="sm" disabled={decide.isPending} onClick={() => run("approve")}>
              <CheckIcon />
              Approve and run
            </Button>
          )}
          <Button
            size="sm"
            variant="outline"
            disabled={decide.isPending}
            onClick={() => run("reject")}
          >
            <XIcon />
            {action.canApprove ? "Reject" : "Cancel"}
          </Button>
          {!action.canApprove && (
            <span className="self-center text-xs text-muted-foreground">
              Your role cannot approve this.
            </span>
          )}
        </div>
      )}

      <div className="text-xs text-muted-foreground">
        Chosen by {action.plannerMode === "LLM" ? "the AI model" : "keyword rules"} ·{" "}
        {formatRelativeTime(action.createdAt)} · trace {action.correlationId.slice(0, 8)}
      </div>
    </div>
  );
}

function ResultDetails({ result }: { result: Record<string, unknown> }) {
  const environments = result.environments as Record<string, unknown>[] | undefined;
  const lines = (result.lines ?? result.evidence) as string[] | undefined;
  const actions = result.recommendedActions as string[] | undefined;
  const scalars = Object.entries(result).filter(
    ([key, value]) =>
      !["environments", "lines", "evidence", "recommendedActions", "deploymentId"].includes(key) &&
      (typeof value === "string" || typeof value === "number" || typeof value === "boolean"),
  );

  return (
    <div className="grid gap-2">
      {environments && environments.length > 0 && (
        <table className="w-full text-xs">
          <thead className="text-left text-muted-foreground">
            <tr>
              <th className="py-1 font-normal">Environment</th>
              <th className="font-normal">Status</th>
              <th className="font-normal">Uptime</th>
              <th className="font-normal">Latest deployment</th>
            </tr>
          </thead>
          <tbody>
            {environments.map((row) => (
              <tr key={String(row.environment)} className="border-t">
                <td className="py-1">{String(row.environment)}</td>
                <td>
                  <Badge variant={row.status === "UP" ? "secondary" : "outline"}>
                    {String(row.status)}
                  </Badge>
                </td>
                <td>{row.uptimePercent !== undefined ? `${String(row.uptimePercent)}%` : "–"}</td>
                <td>
                  {row.latestDeployment ? String(row.latestDeployment) : "none"}
                  {row.commit ? ` (${String(row.commit)})` : ""}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {scalars.length > 0 && (
        <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-0.5 text-xs">
          {scalars.map(([key, value]) => (
            <div key={key} className="contents">
              <dt className="text-muted-foreground">{key}</dt>
              <dd className="break-words">{String(value)}</dd>
            </div>
          ))}
        </dl>
      )}
      {actions && actions.length > 0 && (
        <ol className="list-decimal space-y-0.5 pl-5 text-xs">
          {actions.map((item) => (
            <li key={item}>{item}</li>
          ))}
        </ol>
      )}
      {lines && lines.length > 0 && (
        <pre className="max-h-64 overflow-auto rounded bg-muted p-2 font-mono text-xs whitespace-pre-wrap">
          {lines.join("\n")}
        </pre>
      )}
    </div>
  );
}
