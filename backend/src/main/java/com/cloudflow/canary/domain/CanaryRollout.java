package com.cloudflow.canary.domain;

import com.cloudflow.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A staged release of a canary deployment next to the environment's stable deployment. */
@Entity
@Table(name = "canary_rollouts")
public class CanaryRollout extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  @Column(nullable = false, updatable = false)
  private UUID environmentId;

  @Column(nullable = false, updatable = false)
  private UUID stableDeploymentId;

  @Column(nullable = false, updatable = false)
  private UUID canaryDeploymentId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private RolloutStatus status;

  /** 0 while starting; then 1-based index into the stage weights. */
  @Column(nullable = false)
  private int currentStage;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false, updatable = false)
  private List<Integer> stageWeights;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false, updatable = false)
  private CanaryPolicy policy;

  @Column(nullable = false, updatable = false)
  private boolean syntheticTraffic;

  @Column(nullable = false)
  private int canaryWeight;

  @Column(updatable = false)
  private UUID startedBy;

  private UUID decidedBy;

  @Column(nullable = false, updatable = false)
  private Instant startedAt;

  private Instant completedAt;
  private String failureReason;

  protected CanaryRollout() {}

  public CanaryRollout(
      UUID organizationId,
      UUID projectId,
      UUID environmentId,
      UUID stableDeploymentId,
      UUID canaryDeploymentId,
      List<Integer> stageWeights,
      CanaryPolicy policy,
      boolean syntheticTraffic,
      UUID startedBy,
      Instant now) {
    this.organizationId = organizationId;
    this.projectId = projectId;
    this.environmentId = environmentId;
    this.stableDeploymentId = stableDeploymentId;
    this.canaryDeploymentId = canaryDeploymentId;
    this.stageWeights = List.copyOf(stageWeights);
    this.policy = policy;
    this.syntheticTraffic = syntheticTraffic;
    this.startedBy = startedBy;
    this.startedAt = now;
    this.status = RolloutStatus.STARTING;
  }

  /** Enters stage {@code stage} (1-based) and sends its share of traffic to the canary. */
  public int enterStage(int stage) {
    this.currentStage = stage;
    this.canaryWeight = stageWeights.get(stage - 1);
    this.status = RolloutStatus.PROGRESSING;
    return canaryWeight;
  }

  public boolean isLastStage() {
    return currentStage == stageWeights.size();
  }

  public void pause(UUID by, String reason) {
    this.status = RolloutStatus.PAUSED;
    this.decidedBy = by;
    this.failureReason = reason;
  }

  public void resume(UUID by) {
    this.status = RolloutStatus.PROGRESSING;
    this.decidedBy = by;
    this.failureReason = null;
  }

  public void succeed(Instant now) {
    this.status = RolloutStatus.SUCCEEDED;
    this.canaryWeight = 100;
    this.completedAt = now;
  }

  /** All traffic back to stable. */
  public void abort(RolloutStatus end, UUID by, String reason, Instant now) {
    this.status = end;
    this.canaryWeight = 0;
    this.decidedBy = by;
    this.failureReason = reason;
    this.completedAt = now;
  }

  public UUID getOrganizationId() {
    return organizationId;
  }

  public UUID getProjectId() {
    return projectId;
  }

  public UUID getEnvironmentId() {
    return environmentId;
  }

  public UUID getStableDeploymentId() {
    return stableDeploymentId;
  }

  public UUID getCanaryDeploymentId() {
    return canaryDeploymentId;
  }

  public RolloutStatus getStatus() {
    return status;
  }

  public int getCurrentStage() {
    return currentStage;
  }

  public List<Integer> getStageWeights() {
    return stageWeights;
  }

  public CanaryPolicy getPolicy() {
    return policy;
  }

  public boolean isSyntheticTraffic() {
    return syntheticTraffic;
  }

  public int getCanaryWeight() {
    return canaryWeight;
  }

  public UUID getStartedBy() {
    return startedBy;
  }

  public UUID getDecidedBy() {
    return decidedBy;
  }

  public Instant getStartedAt() {
    return startedAt;
  }

  public Instant getCompletedAt() {
    return completedAt;
  }

  public String getFailureReason() {
    return failureReason;
  }
}
