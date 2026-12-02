"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ACTIVE_ROLLOUT_STATUSES,
  canaryApi,
  type CanaryRollout,
  type StartCanaryInput,
} from "@/lib/api/canary";
import { queryKeys } from "@/lib/query-keys";

function pollWhileActive(rollouts: CanaryRollout[] | undefined): number | false {
  return rollouts?.some((r) => ACTIVE_ROLLOUT_STATUSES.includes(r.status)) ? 2000 : 15_000;
}

export function useEnvironmentCanaries(environmentId: string) {
  return useQuery({
    queryKey: queryKeys.environments.canaries(environmentId),
    queryFn: () => canaryApi.forEnvironment(environmentId),
    refetchInterval: (query) => pollWhileActive(query.state.data as CanaryRollout[] | undefined),
  });
}

function useInvalidate(environmentId: string) {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: queryKeys.environments.canaries(environmentId) }),
      queryClient.invalidateQueries({ queryKey: ["environments", environmentId, "deployments"] }),
    ]);
}

export function useStartCanary(environmentId: string) {
  const invalidate = useInvalidate(environmentId);
  return useMutation({
    mutationFn: (input: StartCanaryInput) => canaryApi.start(environmentId, input),
    onSuccess: invalidate,
  });
}

export function useCanaryAction(environmentId: string) {
  const invalidate = useInvalidate(environmentId);
  return useMutation({
    mutationFn: (input: { id: string; action: "pause" | "resume" | "rollback" }) =>
      canaryApi[input.action](input.id),
    onSuccess: invalidate,
  });
}
