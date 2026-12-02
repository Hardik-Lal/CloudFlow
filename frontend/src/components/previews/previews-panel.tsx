"use client";

import {
  ExternalLinkIcon,
  GitPullRequestIcon,
  LoaderCircleIcon,
  RefreshCwIcon,
  Trash2Icon,
} from "lucide-react";
import { useState, type FormEvent } from "react";
import { toast } from "sonner";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { QueryState } from "@/components/query-state";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import {
  useCleanupPreview,
  useCreatePreview,
  usePreviews,
  useRedeployPreview,
} from "@/hooks/use-previews";
import { errorMessage } from "@/lib/api/errors";
import type { Preview } from "@/lib/api/previews";
import type { Project } from "@/lib/api/types";
import { shortSha } from "@/lib/deployments";
import { formatRelativeTime } from "@/lib/format";
import { PREVIEW_STATUS_LABELS } from "@/lib/rollouts";

const WORKING = new Set(["QUEUED", "BUILDING", "DEPLOYING", "CLEANING"]);

/** Pull-request previews: one temporary environment per open PR, built from its exact commit. */
export function PreviewsPanel({ project }: { project: Project }) {
  const previews = usePreviews(project.id);
  const canDeploy = project.permissions.includes("DEPLOYMENT_TRIGGER");
  const [showRemoved, setShowRemoved] = useState(false);

  return (
    <div className="grid gap-6 lg:grid-cols-3">
      <div className="space-y-4 lg:col-span-2">
        <QueryState isPending={previews.isPending} error={previews.error} skeletonClassName="h-40">
          {() => {
            const all = previews.data ?? [];
            const visible = showRemoved ? all : all.filter((p) => p.status !== "DELETED");
            return (
              <>
                {visible.length === 0 && (
                  <Card>
                    <CardContent className="py-6 text-sm text-muted-foreground">
                      No previews yet. Open a pull request (with the GitHub webhook set up) or
                      create one from a PR number.
                    </CardContent>
                  </Card>
                )}
                {visible.map((preview) => (
                  <PreviewCard
                    key={preview.id}
                    preview={preview}
                    projectId={project.id}
                    canDeploy={canDeploy}
                  />
                ))}
                {all.some((p) => p.status === "DELETED") && (
                  <Button variant="ghost" size="sm" onClick={() => setShowRemoved(!showRemoved)}>
                    {showRemoved ? "Hide removed previews" : "Show removed previews"}
                  </Button>
                )}
              </>
            );
          }}
        </QueryState>
      </div>
      <div className="space-y-6">
        {canDeploy && <CreatePreviewCard projectId={project.id} />}
        <Card>
          <CardHeader>
            <CardTitle className="text-base">How previews work</CardTitle>
          </CardHeader>
          <CardContent>
            <ul className="list-disc space-y-1 pl-5 text-sm text-muted-foreground">
              <li>Opening or updating a PR builds its exact head commit.</li>
              <li>Each preview gets its own URL and an isolated network or namespace.</li>
              <li>Only non-secret variables from Development are passed in; never Production.</li>
              <li>Closing the PR, or 48 h without activity, removes it and its data.</li>
            </ul>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}

function PreviewCard({
  preview,
  projectId,
  canDeploy,
}: {
  preview: Preview;
  projectId: string;
  canDeploy: boolean;
}) {
  const redeploy = useRedeployPreview(projectId);
  const cleanup = useCleanupPreview(projectId);
  const working = WORKING.has(preview.status);
  const removed = preview.status === "DELETED";
  const outdated =
    preview.deployedCommitSha !== null && preview.deployedCommitSha !== preview.commitSha;

  return (
    <Card className={removed ? "opacity-60" : undefined}>
      <CardHeader>
        <CardTitle className="flex flex-wrap items-center gap-2 text-base">
          <GitPullRequestIcon className="size-4" />
          {preview.pullRequestUrl ? (
            <a
              href={preview.pullRequestUrl}
              target="_blank"
              rel="noreferrer"
              className="hover:underline"
            >
              PR #{preview.pullRequestNumber}
            </a>
          ) : (
            <>PR #{preview.pullRequestNumber}</>
          )}
          <span className="font-normal text-muted-foreground">
            {preview.pullRequestTitle ?? preview.branch}
          </span>
          <Badge
            variant={
              preview.status === "FAILED"
                ? "destructive"
                : preview.status === "READY"
                  ? "secondary"
                  : "outline"
            }
          >
            {working && <LoaderCircleIcon className="animate-spin" />}
            {PREVIEW_STATUS_LABELS[preview.status]}
          </Badge>
        </CardTitle>
        <CardDescription>
          {preview.branch} · commit {shortSha(preview.commitSha)}
          {outdated && ` (running ${shortSha(preview.deployedCommitSha)})`} ·{" "}
          {preview.target === "KUBERNETES" ? `namespace ${preview.namespace}` : "Docker"} ·{" "}
          {preview.triggerSource === "WEBHOOK" ? "from webhook" : "created manually"}
          {preview.authorLogin && ` · by ${preview.authorLogin}`}
        </CardDescription>
      </CardHeader>
      <CardContent className="grid gap-3 text-sm">
        {preview.status === "READY" && (preview.url ?? preview.directUrl) && (
          <div className="flex flex-wrap gap-3">
            {preview.url && (
              <a
                href={preview.url}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1 font-medium text-primary hover:underline"
              >
                {preview.url} <ExternalLinkIcon className="size-3" />
              </a>
            )}
            {preview.directUrl && (
              <a
                href={preview.directUrl}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1 text-muted-foreground hover:underline"
              >
                direct: {preview.directUrl} <ExternalLinkIcon className="size-3" />
              </a>
            )}
          </div>
        )}
        {preview.errorSummary && <p className="text-destructive">{preview.errorSummary}</p>}
        {preview.logTail && (preview.status === "FAILED" || working) && (
          <pre className="max-h-48 overflow-auto rounded bg-muted p-2 font-mono text-xs whitespace-pre-wrap">
            {preview.logTail}
          </pre>
        )}
        <div className="text-xs text-muted-foreground">
          {removed
            ? `Removed ${formatRelativeTime(preview.deletedAt)}`
            : `Last activity ${formatRelativeTime(preview.lastActivityAt)} · expires ${formatRelativeTime(preview.expiresAt)}`}
          {preview.cleanupStatus === "FAILED" && " · cleanup failed, retrying"}
        </div>
        {canDeploy && !removed && (
          <div className="flex flex-wrap gap-2">
            <Button
              size="sm"
              variant="outline"
              disabled={working || redeploy.isPending}
              onClick={() =>
                redeploy.mutate(preview.id, {
                  onSuccess: () => toast.success("Rebuilding from the PR head"),
                  onError: (e) => toast.error(errorMessage(e)),
                })
              }
            >
              <RefreshCwIcon />
              Redeploy
            </Button>
            <ConfirmDialog
              trigger={
                <Button size="sm" variant="outline" disabled={cleanup.isPending}>
                  <Trash2Icon />
                  Remove
                </Button>
              }
              title={`Remove the preview of PR #${preview.pullRequestNumber}?`}
              description="Its container or namespace, image tag and data volume are deleted. Pushing to the PR again creates a new preview."
              confirmLabel="Remove preview"
              onConfirm={() =>
                cleanup.mutate(preview.id, {
                  onSuccess: () => toast.success("Preview removal started"),
                  onError: (e) => toast.error(errorMessage(e)),
                })
              }
            />
          </div>
        )}
      </CardContent>
    </Card>
  );
}

function CreatePreviewCard({ projectId }: { projectId: string }) {
  const [number, setNumber] = useState("");
  const create = useCreatePreview(projectId);

  function submit(event: FormEvent) {
    event.preventDefault();
    const value = Number.parseInt(number, 10);
    if (!Number.isInteger(value) || value < 1) {
      toast.error("Enter a pull request number");
      return;
    }
    create.mutate(value, {
      onSuccess: () => {
        toast.success(`Preview of PR #${value} queued`);
        setNumber("");
      },
      onError: (e) => toast.error(errorMessage(e)),
    });
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-base">Create a preview</CardTitle>
        <CardDescription>
          For an open pull request, without waiting for the webhook.
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={submit} className="flex gap-2">
          <Input
            aria-label="Pull request number"
            inputMode="numeric"
            placeholder="PR number, e.g. 4"
            value={number}
            onChange={(e) => setNumber(e.target.value)}
          />
          <Button type="submit" disabled={create.isPending}>
            Create
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
