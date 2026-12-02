package com.cloudflow.autoscaling.kubernetes;

import java.time.Instant;
import java.util.List;

/**
 * What the Horizontal Pod Autoscaler reports.
 *
 * @param cpuPercent current average CPU utilization (% of the request); {@code null} when metrics
 *     are unavailable
 * @param conditions e.g. "ScalingActive=False (FailedGetResourceMetric): …"
 */
public record HpaStatus(
    Integer currentReplicas,
    Integer desiredReplicas,
    Integer cpuPercent,
    Instant lastScaleTime,
    List<Condition> conditions) {

  public record Condition(String type, String status, String reason, String message) {
    @Override
    public String toString() {
      return type
          + "="
          + status
          + (reason == null ? "" : " (" + reason + ")")
          + (message == null ? "" : ": " + message);
    }
  }

  /** The condition that explains a problem, if any (metrics missing, scaling limited, …). */
  public String problem() {
    return conditions.stream()
        .filter(
            c ->
                ("ScalingActive".equals(c.type()) || "AbleToScale".equals(c.type()))
                    && "False".equals(c.status()))
        .map(Condition::toString)
        .findFirst()
        .orElse(null);
  }

  /** A short reason for the latest scaling decision. */
  public String summary() {
    return conditions.stream()
        .filter(c -> "AbleToScale".equals(c.type()) || "ScalingLimited".equals(c.type()))
        .filter(c -> c.message() != null)
        .map(Condition::toString)
        .reduce((a, b) -> a + "; " + b)
        .orElse("HPA adjusted replicas");
  }
}
