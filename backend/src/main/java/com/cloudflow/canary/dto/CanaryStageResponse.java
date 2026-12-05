package com.cloudflow.canary.dto;

import com.cloudflow.canary.domain.CanaryRolloutStage;
import com.cloudflow.canary.domain.StageDecision;
import java.time.Instant;
import java.util.Map;

public record CanaryStageResponse(
    int stageNumber,
    int stableWeight,
    int canaryWeight,
    Instant observationStartedAt,
    Instant observationEndedAt,
    Map<String, Object> metrics,
    StageDecision decision,
    String decisionReason,
    String decidedBy) {

  public static CanaryStageResponse from(CanaryRolloutStage stage, String decidedBy) {
    return new CanaryStageResponse(
        stage.getStageNumber(),
        stage.getStableWeight(),
        stage.getCanaryWeight(),
        stage.getObservationStartedAt(),
        stage.getObservationEndedAt(),
        stage.getMetricsJson(),
        stage.getDecision(),
        stage.getDecisionReason(),
        decidedBy);
  }
}
