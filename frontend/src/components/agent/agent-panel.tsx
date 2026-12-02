"use client";

import { BotIcon, MessageSquarePlusIcon, SendIcon, ShieldCheckIcon } from "lucide-react";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { toast } from "sonner";
import { QueryState } from "@/components/query-state";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import {
  useAgentApprovals,
  useAgentSession,
  useAgentSessions,
  useCreateAgentSession,
  useSendAgentMessage,
} from "@/hooks/use-agent";
import { useEnvironments } from "@/hooks/use-environments";
import type { AgentAction, AgentMessage } from "@/lib/api/agent";
import { errorMessage } from "@/lib/api/errors";
import type { Project } from "@/lib/api/types";
import { ENVIRONMENT_LABELS } from "@/lib/environments";
import { formatRelativeTime } from "@/lib/format";
import { cn } from "@/lib/utils";
import { AgentActionCard } from "./agent-action-card";

const EXAMPLES = [
  "Show unhealthy environments",
  "Explain the latest deployment failure",
  "Show the CPU and memory usage",
  "Deploy the latest commit to development",
];

/** Natural-language operations: the agent proposes, CloudFlow authorizes, a person approves. */
export function AgentPanel({ project }: { project: Project }) {
  const canUse = project.permissions.includes("AI_USE");
  const sessions = useAgentSessions(project.id);
  const [sessionId, setSessionId] = useState<string | null>(null);

  // Open the most recent conversation by default.
  const activeSessionId = sessionId ?? sessions.data?.[0]?.id ?? null;

  if (!canUse) {
    return (
      <Card>
        <CardContent className="py-6 text-sm text-muted-foreground">
          Your role does not allow using the AI agent in this organization.
        </CardContent>
      </Card>
    );
  }

  return (
    <QueryState isPending={sessions.isPending} error={sessions.error} skeletonClassName="h-64">
      {() => (
        <div className="grid gap-6 lg:grid-cols-3">
          <div className="lg:col-span-2">
            <Conversation
              project={project}
              sessionId={activeSessionId}
              onSessionChange={setSessionId}
            />
          </div>
          <div className="space-y-6">
            <PendingApprovals project={project} />
            <SafetyCard />
          </div>
        </div>
      )}
    </QueryState>
  );
}

function Conversation({
  project,
  sessionId,
  onSessionChange,
}: {
  project: Project;
  sessionId: string | null;
  onSessionChange: (id: string) => void;
}) {
  const [text, setText] = useState("");
  const [environmentId, setEnvironmentId] = useState<string>("auto");
  const sessions = useAgentSessions(project.id);
  const session = useAgentSession(sessionId);
  const createSession = useCreateAgentSession(project.id);
  const send = useSendAgentMessage(project.id);
  const environments = useEnvironments(project.id);
  const bottom = useRef<HTMLDivElement>(null);

  const messages = session.data?.messages ?? [];
  const actionsById = new Map((session.data?.actions ?? []).map((a) => [a.id, a]));

  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: "smooth", block: "nearest" });
  }, [messages.length]);

  async function submit(content: string) {
    let target = sessionId;
    if (target === null) {
      try {
        target = (await createSession.mutateAsync()).id;
        onSessionChange(target);
      } catch (error) {
        toast.error(errorMessage(error));
        return;
      }
    }
    // The id lets the backend answer a retried request once instead of acting twice.
    send.mutate(
      {
        sessionId: target,
        content,
        clientMessageId: crypto.randomUUID(),
        environmentId: environmentId === "auto" ? undefined : environmentId,
      },
      {
        onSuccess: (turn) => {
          setText("");
          if (turn.plannerMode === "NONE") {
            toast.warning("The AI service is unavailable");
          }
        },
        onError: (error) => toast.error(errorMessage(error)),
      },
    );
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (text.trim().length > 0) {
      void submit(text.trim());
    }
  }

  const busy = send.isPending || createSession.isPending;
  const sessionItems: Record<string, string> = Object.fromEntries(
    (sessions.data ?? []).map((s) => [
      s.id,
      `${s.title ?? "New conversation"} · ${formatRelativeTime(s.updatedAt)}`,
    ]),
  );
  const environmentItems: Record<string, string> = {
    auto: "Environment: from message",
    ...Object.fromEntries(
      (environments.data ?? []).map((env) => [env.id, ENVIRONMENT_LABELS[env.type]]),
    ),
  };

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <BotIcon className="size-5" />
          AI DevOps Agent
        </CardTitle>
        <CardDescription>
          Ask about status, metrics and logs, or ask it to deploy, restart, roll back or scale.
          Lookups run at once; changes wait for your approval.
        </CardDescription>
        <div className="flex flex-wrap items-center gap-2 pt-2">
          {Object.keys(sessionItems).length > 0 && sessionId && (
            <Select
              items={sessionItems}
              value={sessionId}
              onValueChange={(value) => value && onSessionChange(value)}
            >
              <SelectTrigger className="w-72" aria-label="Conversation">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {Object.entries(sessionItems).map(([value, label]) => (
                  <SelectItem key={value} value={value}>
                    {label}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
          <Button
            variant="outline"
            size="sm"
            disabled={busy}
            onClick={() =>
              createSession.mutate(undefined, {
                onSuccess: (created) => onSessionChange(created.id),
                onError: (error) => toast.error(errorMessage(error)),
              })
            }
          >
            <MessageSquarePlusIcon />
            New conversation
          </Button>
        </div>
      </CardHeader>
      <CardContent className="grid gap-4">
        <div
          className="grid max-h-[32rem] min-h-40 gap-3 overflow-y-auto rounded-lg border bg-muted/20 p-3"
          aria-live="polite"
        >
          {messages.length === 0 && (
            <p className="m-auto text-sm text-muted-foreground">
              No messages yet. Try one of the examples below.
            </p>
          )}
          {messages.map((message) => (
            <MessageBubble
              key={message.id}
              message={message}
              action={message.actionId ? actionsById.get(message.actionId) : undefined}
              project={project}
            />
          ))}
          {busy && <p className="text-sm text-muted-foreground">The agent is working…</p>}
          <div ref={bottom} />
        </div>
        <form onSubmit={handleSubmit} className="grid gap-3">
          <Textarea
            aria-label="Message to the agent"
            placeholder="Deploy the latest commit to staging"
            value={text}
            onChange={(event) => setText(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === "Enter" && !event.shiftKey) {
                event.preventDefault();
                handleSubmit(event);
              }
            }}
            maxLength={1000}
            rows={2}
          />
          <div className="flex flex-wrap items-center gap-2">
            <Select
              items={environmentItems}
              value={environmentId}
              onValueChange={(value) => value && setEnvironmentId(value)}
            >
              <SelectTrigger className="w-56" aria-label="Environment scope">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {Object.entries(environmentItems).map(([value, label]) => (
                  <SelectItem key={value} value={value}>
                    {label}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
            <Button type="submit" disabled={busy || text.trim().length === 0}>
              <SendIcon />
              Send
            </Button>
          </div>
          <div className="flex flex-wrap gap-2">
            {EXAMPLES.map((example) => (
              <Button
                key={example}
                type="button"
                size="xs"
                variant="outline"
                disabled={busy}
                onClick={() => void submit(example)}
              >
                {example}
              </Button>
            ))}
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

function MessageBubble({
  message,
  action,
  project,
}: {
  message: AgentMessage;
  action?: AgentAction;
  project: Project;
}) {
  const mine = message.role === "USER";
  return (
    <div className={cn("grid gap-2", mine ? "justify-items-end" : "justify-items-start")}>
      <div
        className={cn(
          "max-w-[85%] rounded-lg px-3 py-2 text-sm whitespace-pre-wrap",
          mine ? "bg-primary text-primary-foreground" : "border bg-background",
        )}
      >
        {message.content}
      </div>
      {action && (
        <div className="w-full max-w-[85%]">
          <AgentActionCard action={action} projectId={project.id} />
        </div>
      )}
    </div>
  );
}

function PendingApprovals({ project }: { project: Project }) {
  const approvals = useAgentApprovals(project.id);
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-base">Waiting for approval</CardTitle>
        <CardDescription>
          Changes proposed by anyone in this project. Production changes need someone allowed to
          deploy to Production.
        </CardDescription>
      </CardHeader>
      <CardContent className="grid gap-3">
        <QueryState
          isPending={approvals.isPending}
          error={approvals.error}
          skeletonClassName="h-16"
        >
          {() =>
            (approvals.data ?? []).length === 0 ? (
              <p className="text-sm text-muted-foreground">Nothing is waiting.</p>
            ) : (
              (approvals.data ?? []).map((action) => (
                <AgentActionCard key={action.id} action={action} projectId={project.id} compact />
              ))
            )
          }
        </QueryState>
      </CardContent>
    </Card>
  );
}

function SafetyCard() {
  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-base">
          <ShieldCheckIcon className="size-4" />
          How the agent stays safe
        </CardTitle>
      </CardHeader>
      <CardContent>
        <ul className="list-disc space-y-1 pl-5 text-sm text-muted-foreground">
          <li>It can only choose from eight fixed tools; it never runs shell commands.</li>
          <li>CloudFlow checks your role before every lookup and again before every change.</li>
          <li>Deploy, restart, roll back and scale always wait for approval, which expires.</li>
          <li>Secrets are masked in messages, logs and anything sent to the AI service.</li>
          <li>Every proposal, approval and result is in the organization audit log.</li>
        </ul>
      </CardContent>
    </Card>
  );
}
