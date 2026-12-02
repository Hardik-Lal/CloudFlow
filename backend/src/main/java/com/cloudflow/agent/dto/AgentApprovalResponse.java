package com.cloudflow.agent.dto;

import com.cloudflow.agent.domain.AgentActionApproval;
import java.time.Instant;
import java.util.UUID;

public record AgentApprovalResponse(
    String requiredPermission,
    String status,
    Instant expiresAt,
    UUID requestedBy,
    UUID decidedBy,
    Instant decidedAt) {

  public static AgentApprovalResponse from(AgentActionApproval approval) {
    return new AgentApprovalResponse(
        approval.getRequiredPermission().name(),
        approval.getStatus().name(),
        approval.getExpiresAt(),
        approval.getRequestedBy(),
        approval.getDecidedBy(),
        approval.getDecidedAt());
  }
}
