package com.cloudflow.autoscaling.dto;

import com.cloudflow.autoscaling.domain.ScalingEvent;
import com.cloudflow.autoscaling.domain.ScalingEventSource;
import java.time.Instant;

public record ScalingEventResponse(
    long id,
    Integer previousReplicas,
    Integer desiredReplicas,
    Integer currentReplicas,
    Integer cpuPercent,
    Instant observedAt,
    String reason,
    ScalingEventSource source) {

  public static ScalingEventResponse from(ScalingEvent event) {
    return new ScalingEventResponse(
        event.getId(),
        event.getPreviousReplicas(),
        event.getDesiredReplicas(),
        event.getCurrentReplicas(),
        event.getCpuPercent(),
        event.getObservedAt(),
        event.getReason(),
        event.getSource());
  }
}
