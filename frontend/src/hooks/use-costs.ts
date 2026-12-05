"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { costsApi } from "@/lib/api/costs";
import { queryKeys } from "@/lib/query-keys";

export function useProjectCosts(projectId: string) {
  return useQuery({
    queryKey: queryKeys.projects.costs(projectId),
    queryFn: () => costsApi.project(projectId),
  });
}

export function useOrganizationCosts(organizationId: string) {
  return useQuery({
    queryKey: queryKeys.organizations.costs(organizationId),
    queryFn: () => costsApi.organization(organizationId),
  });
}

export function useRecalculateCosts(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => costsApi.recalculate(projectId),
    onSuccess: (data) => queryClient.setQueryData(queryKeys.projects.costs(projectId), data),
  });
}

export function useRecommendationAction(projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: { id: string; action: "ACCEPT" | "DISMISS" | "EXPLAIN" }) =>
      input.action === "EXPLAIN"
        ? costsApi.explain(input.id)
        : costsApi.review(input.id, input.action),
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.projects.costs(projectId) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.projects.previews(projectId) }),
      ]),
  });
}
