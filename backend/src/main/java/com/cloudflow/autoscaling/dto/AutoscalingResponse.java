package com.cloudflow.autoscaling.dto;

import com.cloudflow.autoscaling.domain.SyncStatus;
import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.environment.domain.EnvironmentType;
import java.time.Instant;
import java.util.UUID;

/**
 * One environment's autoscaling: whether it is possible here, the policy, and what Kubernetes
 * reports.
 *
 * @param available false with {@code unavailableReason} when the environment cannot autoscale
 *     (Kubernetes disabled, Docker target, …)
 * @param configured whether a policy exists (enabled or not)
 */
public record AutoscalingResponse(
    UUID environmentId,
    EnvironmentType environmentType,
    DeploymentTarget target,
    boolean available,
    String unavailableReason,
    boolean configured,
    boolean enabled,
    Integer minReplicas,
    Integer maxReplicas,
    Integer cpuTargetPercent,
    Integer memoryTargetPercent,
    SyncStatus syncStatus,
    String lastError,
    String workloadName,
    Integer currentReplicas,
    Integer desiredReplicas,
    Integer currentCpuPercent,
    Instant lastScaleTime,
    Instant lastSyncedAt,
    Boolean metricsAvailable) {}
