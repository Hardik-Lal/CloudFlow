package com.cloudflow.canary.service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What was measured for one stage. Request counts come from the edge router's metrics (in
 * Prometheus) for the observation window; CPU and container state from the runtime.
 *
 * @param canaryP95Ms {@code null} when no latency histogram is available
 * @param canaryCpuPercentOfLimit canary CPU as a share of its CPU limit; {@code null} if unknown
 */
public record CanaryMeasurement(
    long windowSeconds,
    double canaryRequests,
    double canaryErrors,
    Double canaryP95Ms,
    double stableRequests,
    double stableErrors,
    Double stableP95Ms,
    Double canaryCpuPercentOfLimit,
    boolean canaryRunning,
    int canaryRestarts) {

  public double canaryErrorRatePercent() {
    return canaryRequests <= 0 ? 0 : canaryErrors / canaryRequests * 100;
  }

  public double stableErrorRatePercent() {
    return stableRequests <= 0 ? 0 : stableErrors / stableRequests * 100;
  }

  /** The evidence stored with the stage and shown in the rollout history. */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("windowSeconds", windowSeconds);
    map.put("canaryRequests", round(canaryRequests));
    map.put("canaryErrors", round(canaryErrors));
    map.put("canaryErrorRatePercent", round(canaryErrorRatePercent()));
    map.put("canaryP95Ms", canaryP95Ms == null ? null : round(canaryP95Ms));
    map.put("stableRequests", round(stableRequests));
    map.put("stableErrorRatePercent", round(stableErrorRatePercent()));
    map.put("stableP95Ms", stableP95Ms == null ? null : round(stableP95Ms));
    map.put(
        "canaryCpuPercentOfLimit",
        canaryCpuPercentOfLimit == null ? null : round(canaryCpuPercentOfLimit));
    map.put("canaryRunning", canaryRunning);
    map.put("canaryRestarts", canaryRestarts);
    return map;
  }

  static double round(double value) {
    return Math.round(value * 100) / 100.0;
  }
}
