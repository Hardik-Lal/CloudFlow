package com.cloudflow.canary.domain;

import com.cloudflow.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One traffic step of a rollout: its weights, the measured metrics and the decision made. */
@Entity
@Table(name = "canary_rollout_stages")
public class CanaryRolloutStage extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID rolloutId;

  @Column(nullable = false, updatable = false)
  private int stageNumber;

  @Column(nullable = false, updatable = false)
  private int stableWeight;

  @Column(nullable = false, updatable = false)
  private int canaryWeight;

  private Instant observationStartedAt;
  private Instant observationEndedAt;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false)
  private Map<String, Object> metricsJson = new LinkedHashMap<>();

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private StageDecision decision;

  private String decisionReason;
  private UUID decidedBy;

  protected CanaryRolloutStage() {}

  public CanaryRolloutStage(
      UUID rolloutId, int stageNumber, int canaryWeight, Instant observeFrom) {
    this.rolloutId = rolloutId;
    this.stageNumber = stageNumber;
    this.canaryWeight = canaryWeight;
    this.stableWeight = 100 - canaryWeight;
    this.observationStartedAt = observeFrom;
    this.decision = StageDecision.OBSERVING;
    this.decisionReason = "Observing for at least the configured window";
  }

  public void observe(Map<String, Object> metrics, String note) {
    this.metricsJson = new LinkedHashMap<>(metrics);
    this.decisionReason = note;
  }

  public void decide(
      StageDecision decision, String reason, Map<String, Object> metrics, UUID by, Instant now) {
    this.decision = decision;
    this.decisionReason = reason;
    if (metrics != null) {
      this.metricsJson = new LinkedHashMap<>(metrics);
    }
    this.decidedBy = by;
    this.observationEndedAt = now;
  }

  /** Restarts the observation window (after a resume). */
  public void restartObservation(Instant from) {
    this.observationStartedAt = from;
    this.observationEndedAt = null;
    this.decision = StageDecision.OBSERVING;
    this.decisionReason = "Observing again after resume";
  }

  public UUID getRolloutId() {
    return rolloutId;
  }

  public int getStageNumber() {
    return stageNumber;
  }

  public int getStableWeight() {
    return stableWeight;
  }

  public int getCanaryWeight() {
    return canaryWeight;
  }

  public Instant getObservationStartedAt() {
    return observationStartedAt;
  }

  public Instant getObservationEndedAt() {
    return observationEndedAt;
  }

  public Map<String, Object> getMetricsJson() {
    return metricsJson;
  }

  public StageDecision getDecision() {
    return decision;
  }

  public String getDecisionReason() {
    return decisionReason;
  }

  public UUID getDecidedBy() {
    return decidedBy;
  }
}
