package com.cloudflow.agent.dto;

import com.cloudflow.agent.domain.AgentAction;
import com.cloudflow.agent.domain.AgentActionApproval;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * An action as the UI shows it. {@code mutates} separates proposals that change infrastructure from
 * read-only lookups; {@code canApprove} says whether the caller may approve it now.
 */
public record AgentActionResponse(
    UUID id,
    UUID sessionId,
    UUID projectId,
    String tool,
    String toolLabel,
    boolean mutates,
    UUID environmentId,
    String environmentType,
    Map<String, String> arguments,
    String status,
    String risk,
    String plannerMode,
    UUID requestedBy,
    String resultSummary,
    Map<String, Object> result,
    UUID deploymentId,
    UUID correlationId,
    Instant createdAt,
    Instant completedAt,
    AgentApprovalResponse approval,
    boolean canApprove) {

  public static AgentActionResponse from(
      AgentAction action, AgentActionApproval approval, boolean canApprove) {
    return new AgentActionResponse(
        action.getId(),
        action.getSessionId(),
        action.getProjectId(),
        action.getToolName().wireName(),
        action.getToolName().label(),
        action.getToolName().mutates(),
        action.getEnvironmentId(),
        action.getEnvironmentType() == null ? null : action.getEnvironmentType().name(),
        action.getArguments(),
        action.getStatus().name(),
        action.getRisk().name(),
        action.getPlannerMode().name(),
        action.getRequestedBy(),
        action.getResultSummary(),
        action.getResult(),
        action.getDeploymentId(),
        action.getCorrelationId(),
        action.getCreatedAt(),
        action.getCompletedAt(),
        approval == null ? null : AgentApprovalResponse.from(approval),
        canApprove);
  }
}
