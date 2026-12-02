package com.cloudflow.agent.domain;

import com.cloudflow.common.persistence.BaseEntity;
import com.cloudflow.organization.domain.Permission;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** The approval a mutating action waits for, and who decided it. */
@Entity
@Table(name = "agent_action_approvals")
public class AgentActionApproval extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID actionId;

  @Column(updatable = false)
  private UUID requestedBy;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 40)
  private Permission requiredPermission;

  private UUID decidedBy;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private ApprovalStatus status;

  @Column(nullable = false, updatable = false)
  private Instant expiresAt;

  private Instant decidedAt;

  protected AgentActionApproval() {}

  public AgentActionApproval(
      UUID actionId, UUID requestedBy, Permission requiredPermission, Instant expiresAt) {
    this.actionId = actionId;
    this.requestedBy = requestedBy;
    this.requiredPermission = requiredPermission;
    this.status = ApprovalStatus.PENDING;
    this.expiresAt = expiresAt;
  }

  public boolean isExpired(Instant now) {
    return !now.isBefore(expiresAt);
  }

  public void decide(ApprovalStatus decision, UUID decider, Instant at) {
    this.status = decision;
    this.decidedBy = decider;
    this.decidedAt = at;
  }

  public UUID getActionId() {
    return actionId;
  }

  public UUID getRequestedBy() {
    return requestedBy;
  }

  public Permission getRequiredPermission() {
    return requiredPermission;
  }

  public UUID getDecidedBy() {
    return decidedBy;
  }

  public ApprovalStatus getStatus() {
    return status;
  }

  public Instant getExpiresAt() {
    return expiresAt;
  }

  public Instant getDecidedAt() {
    return decidedAt;
  }
}
