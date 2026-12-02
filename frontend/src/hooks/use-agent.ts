"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { agentApi } from "@/lib/api/agent";
import { queryKeys } from "@/lib/query-keys";

export function useAgentSessions(projectId: string) {
  return useQuery({
    queryKey: queryKeys.projects.agentSessions(projectId),
    queryFn: () => agentApi.sessions(projectId),
  });
}

export function useAgentSession(sessionId: string | null) {
  return useQuery({
    queryKey: queryKeys.agent.session(sessionId ?? "none"),
    queryFn: () => agentApi.session(sessionId!),
    enabled: sessionId !== null,
  });
}

export function useCreateAgentSession(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => agentApi.createSession(projectId),
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: queryKeys.projects.agentSessions(projectId) }),
  });
}

/** Pending approvals in the project: proposals from anyone that the caller may decide on. */
export function useAgentApprovals(projectId: string) {
  return useQuery({
    queryKey: queryKeys.projects.agentApprovals(projectId),
    queryFn: () => agentApi.approvals(projectId),
    refetchInterval: 15_000,
  });
}

export function useSendAgentMessage(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: {
      sessionId: string;
      content: string;
      clientMessageId: string;
      environmentId?: string;
    }) => agentApi.send(input.sessionId, input.content, input.clientMessageId, input.environmentId),
    onSuccess: (_turn, input) =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.agent.session(input.sessionId) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.projects.agentSessions(projectId) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.projects.agentApprovals(projectId) }),
      ]),
  });
}

/** Approving can start a deployment, so deployment and environment data are refreshed too. */
export function useDecideAgentAction(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, decision }: { id: string; decision: "approve" | "reject" }) =>
      decision === "approve" ? agentApi.approve(id) : agentApi.reject(id),
    onSettled: (action) =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: ["agent"] }),
        queryClient.invalidateQueries({ queryKey: queryKeys.projects.agentApprovals(projectId) }),
        queryClient.invalidateQueries({ queryKey: ["projects", projectId] }),
        queryClient.invalidateQueries({ queryKey: ["environments"] }),
        action?.deploymentId
          ? queryClient.invalidateQueries({ queryKey: ["deployments"] })
          : Promise.resolve(),
      ]),
  });
}
