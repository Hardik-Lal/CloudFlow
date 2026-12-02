"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { previewsApi, type Preview } from "@/lib/api/previews";
import { queryKeys } from "@/lib/query-keys";

const WORKING = new Set(["QUEUED", "BUILDING", "DEPLOYING", "CLEANING"]);

export function usePreviews(projectId: string) {
  return useQuery({
    queryKey: queryKeys.projects.previews(projectId),
    queryFn: () => previewsApi.list(projectId),
    // Poll quickly while something builds, slowly otherwise (webhooks create previews).
    refetchInterval: (query) =>
      (query.state.data as Preview[] | undefined)?.some((p) => WORKING.has(p.status))
        ? 3000
        : 15_000,
  });
}

function usePreviewMutation<T>(projectId: string, fn: (input: T) => Promise<Preview>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: fn,
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: queryKeys.projects.previews(projectId) }),
  });
}

export function useCreatePreview(projectId: string) {
  return usePreviewMutation(projectId, (number: number) => previewsApi.create(projectId, number));
}

export function useRedeployPreview(projectId: string) {
  return usePreviewMutation(projectId, (previewId: string) => previewsApi.redeploy(previewId));
}

export function useCleanupPreview(projectId: string) {
  return usePreviewMutation(projectId, (previewId: string) => previewsApi.cleanup(previewId));
}
