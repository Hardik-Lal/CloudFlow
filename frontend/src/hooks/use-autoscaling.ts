"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { autoscalingApi, type UpdateAutoscalingInput } from "@/lib/api/autoscaling";
import { queryKeys } from "@/lib/query-keys";

export function useAutoscaling(environmentId: string) {
  return useQuery({
    queryKey: queryKeys.environments.autoscaling(environmentId),
    queryFn: () => autoscalingApi.get(environmentId),
    refetchInterval: 15_000,
  });
}

export function useScalingEvents(environmentId: string) {
  return useQuery({
    queryKey: queryKeys.environments.scalingEvents(environmentId),
    queryFn: () => autoscalingApi.events(environmentId),
    refetchInterval: 15_000,
  });
}

function useInvalidate(environmentId: string) {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({
        queryKey: queryKeys.environments.autoscaling(environmentId),
      }),
      queryClient.invalidateQueries({
        queryKey: queryKeys.environments.scalingEvents(environmentId),
      }),
    ]);
}

export function useUpdateAutoscaling(environmentId: string) {
  const invalidate = useInvalidate(environmentId);
  return useMutation({
    mutationFn: (input: UpdateAutoscalingInput) => autoscalingApi.update(environmentId, input),
    onSuccess: invalidate,
  });
}

export function useDisableAutoscaling(environmentId: string) {
  const invalidate = useInvalidate(environmentId);
  return useMutation({
    mutationFn: () => autoscalingApi.disable(environmentId),
    onSuccess: invalidate,
  });
}
