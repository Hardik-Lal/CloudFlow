package com.cloudflow.autoscaling.domain;

import com.cloudflow.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Replica bounds and utilization target of one environment, applied as a Kubernetes HPA. */
@Entity
@Table(name = "autoscaling_policies")
public class AutoscalingPolicy extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  @Column(nullable = false, updatable = false)
  private UUID environmentId;

  private String workloadName;

  @Column(nullable = false)
  private int minReplicas;

  @Column(nullable = false)
  private int maxReplicas;

  @Column(nullable = false)
  private int cpuTargetPercent;

  private Integer memoryTargetPercent;

  @Column(nullable = false)
  private boolean enabled = true;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private SyncStatus syncStatus = SyncStatus.PENDING;

  private String lastError;
  private Integer currentReplicas;
  private Integer desiredReplicas;
  private Integer currentCpuPercent;
  private Instant lastScaleTime;
  private Instant lastSyncedAt;
  private UUID updatedBy;

  protected AutoscalingPolicy() {}

  public AutoscalingPolicy(UUID organizationId, UUID projectId, UUID environmentId) {
    this.organizationId = organizationId;
    this.projectId = projectId;
    this.environmentId = environmentId;
  }

  public void configure(
      int minReplicas,
      int maxReplicas,
      int cpuTargetPercent,
      Integer memoryTargetPercent,
      UUID updatedBy) {
    this.minReplicas = minReplicas;
    this.maxReplicas = maxReplicas;
    this.cpuTargetPercent = cpuTargetPercent;
    this.memoryTargetPercent = memoryTargetPercent;
    this.enabled = true;
    this.updatedBy = updatedBy;
    this.syncStatus = SyncStatus.PENDING;
  }

  public void disable(UUID by) {
    this.enabled = false;
    this.updatedBy = by;
    this.syncStatus = SyncStatus.DISABLED;
    this.lastError = null;
  }

  public void applied(String workloadName, Instant now) {
    this.workloadName = workloadName;
    this.syncStatus = SyncStatus.APPLIED;
    this.lastError = null;
    this.lastSyncedAt = now;
  }

  public void waiting(String reason, Instant now) {
    this.syncStatus = SyncStatus.WAITING;
    this.lastError = reason;
    this.lastSyncedAt = now;
  }

  public void error(String reason, Instant now) {
    this.syncStatus = SyncStatus.ERROR;
    this.lastError = reason;
    this.lastSyncedAt = now;
  }

  public void observe(
      Integer current,
      Integer desired,
      Integer cpu,
      Instant lastScale,
      String condition,
      Instant now) {
    this.currentReplicas = current;
    this.desiredReplicas = desired;
    this.currentCpuPercent = cpu;
    this.lastScaleTime = lastScale;
    this.lastSyncedAt = now;
    if (syncStatus == SyncStatus.APPLIED || syncStatus == SyncStatus.ERROR) {
      this.lastError = condition;
    }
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

  public String getWorkloadName() {
    return workloadName;
  }

  public int getMinReplicas() {
    return minReplicas;
  }

  public int getMaxReplicas() {
    return maxReplicas;
  }

  public int getCpuTargetPercent() {
    return cpuTargetPercent;
  }

  public Integer getMemoryTargetPercent() {
    return memoryTargetPercent;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public SyncStatus getSyncStatus() {
    return syncStatus;
  }

  public String getLastError() {
    return lastError;
  }

  public Integer getCurrentReplicas() {
    return currentReplicas;
  }

  public Integer getDesiredReplicas() {
    return desiredReplicas;
  }

  public Integer getCurrentCpuPercent() {
    return currentCpuPercent;
  }

  public Instant getLastScaleTime() {
    return lastScaleTime;
  }

  public Instant getLastSyncedAt() {
    return lastSyncedAt;
  }

  public UUID getUpdatedBy() {
    return updatedBy;
  }
}
