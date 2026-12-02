package com.cloudflow.autoscaling.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A replica count change (or policy change) with the reason Kubernetes or the user gave. */
@Entity
@Table(name = "scaling_events")
public class ScalingEvent {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, updatable = false)
  private UUID policyId;

  @Column(nullable = false, updatable = false)
  private UUID environmentId;

  private Integer previousReplicas;
  private Integer desiredReplicas;
  private Integer currentReplicas;
  private Integer cpuPercent;

  @Column(nullable = false)
  private Instant observedAt;

  @Column(nullable = false, length = 1000)
  private String reason;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private ScalingEventSource source;

  protected ScalingEvent() {}

  public ScalingEvent(
      UUID policyId,
      UUID environmentId,
      Integer previousReplicas,
      Integer desiredReplicas,
      Integer currentReplicas,
      Integer cpuPercent,
      Instant observedAt,
      String reason,
      ScalingEventSource source) {
    this.policyId = policyId;
    this.environmentId = environmentId;
    this.previousReplicas = previousReplicas;
    this.desiredReplicas = desiredReplicas;
    this.currentReplicas = currentReplicas;
    this.cpuPercent = cpuPercent;
    this.observedAt = observedAt;
    this.reason = reason.length() > 1000 ? reason.substring(0, 1000) : reason;
    this.source = source;
  }

  public Long getId() {
    return id;
  }

  public UUID getPolicyId() {
    return policyId;
  }

  public UUID getEnvironmentId() {
    return environmentId;
  }

  public Integer getPreviousReplicas() {
    return previousReplicas;
  }

  public Integer getDesiredReplicas() {
    return desiredReplicas;
  }

  public Integer getCurrentReplicas() {
    return currentReplicas;
  }

  public Integer getCpuPercent() {
    return cpuPercent;
  }

  public Instant getObservedAt() {
    return observedAt;
  }

  public String getReason() {
    return reason;
  }

  public ScalingEventSource getSource() {
    return source;
  }
}
