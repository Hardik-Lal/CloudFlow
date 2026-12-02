package com.cloudflow.canary.dto;

import com.cloudflow.canary.domain.CanaryPolicy;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.environment.domain.EnvironmentType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * @param routeUrl the environment's address on the edge router, where the split applies
 */
public record CanaryRolloutResponse(
    UUID id,
    UUID projectId,
    UUID environmentId,
    EnvironmentType environmentType,
    UUID stableDeploymentId,
    String stableCommitSha,
    UUID canaryDeploymentId,
    String canaryCommitSha,
    String canaryDeploymentStatus,
    RolloutStatus status,
    int currentStage,
    List<Integer> stageWeights,
    int canaryWeight,
    CanaryPolicy policy,
    boolean syntheticTraffic,
    List<String> extraVariableKeys,
    String routeUrl,
    String startedBy,
    String decidedBy,
    Instant startedAt,
    Instant completedAt,
    String failureReason,
    List<CanaryStageResponse> stages) {}
