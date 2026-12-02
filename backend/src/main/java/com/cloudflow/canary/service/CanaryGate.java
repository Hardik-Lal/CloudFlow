package com.cloudflow.canary.service;

import com.cloudflow.canary.domain.CanaryPolicy;
import java.util.Locale;

/**
 * The promotion decision for one stage, as a pure function of the measurement and the policy so it
 * is easy to test and to explain. Order: a stopped canary aborts at once; then enough evidence is
 * required; then every gate must pass.
 */
public final class CanaryGate {

  private static final double MIN_LATENCY_FOR_RATIO_MS = 100;

  private CanaryGate() {}

  public enum Verdict {
    /** Keep observing. */
    WAIT,
    PROMOTE,
    /** Return all traffic to stable. */
    ABORT,
    /** Not enough evidence for too long: a person decides. */
    PAUSE
  }

  public record Decision(Verdict verdict, String reason) {}

  /**
   * @param elapsedSeconds time since the stage's observation started
   * @param maxWaitFactor observation windows to wait for enough traffic before pausing
   */
  public static Decision evaluate(
      CanaryMeasurement m, CanaryPolicy policy, long elapsedSeconds, int maxWaitFactor) {
    if (!m.canaryRunning()) {
      return new Decision(Verdict.ABORT, "The canary container is not running");
    }
    if (m.canaryRestarts() > 0) {
      return new Decision(
          Verdict.ABORT, "The canary container restarted " + m.canaryRestarts() + " time(s)");
    }
    boolean enoughRequests = m.canaryRequests() >= policy.minRequests();
    // With enough requests, a clearly failing canary is stopped without waiting for the window.
    if (enoughRequests && m.canaryErrorRatePercent() > policy.maxErrorRatePercent()) {
      return new Decision(
          Verdict.ABORT,
          String.format(
              Locale.ROOT,
              "Error rate %.1f%% is above the %.1f%% limit (%d of %d requests failed)",
              m.canaryErrorRatePercent(),
              policy.maxErrorRatePercent(),
              Math.round(m.canaryErrors()),
              Math.round(m.canaryRequests())));
    }
    if (elapsedSeconds < policy.observationSeconds()) {
      return new Decision(
          Verdict.WAIT,
          String.format(
              Locale.ROOT,
              "Observing: %d of %d s, %d requests so far",
              elapsedSeconds,
              policy.observationSeconds(),
              Math.round(m.canaryRequests())));
    }
    if (!enoughRequests) {
      if (elapsedSeconds >= policy.observationSeconds() * maxWaitFactor) {
        return new Decision(
            Verdict.PAUSE,
            String.format(
                Locale.ROOT,
                "Not enough traffic to decide: %d of %d required canary requests after %d s",
                Math.round(m.canaryRequests()),
                policy.minRequests(),
                elapsedSeconds));
      }
      return new Decision(
          Verdict.WAIT,
          String.format(
              Locale.ROOT,
              "Waiting for at least %d canary requests (%d so far)",
              policy.minRequests(),
              Math.round(m.canaryRequests())));
    }
    if (m.canaryP95Ms() != null) {
      if (m.canaryP95Ms() > policy.maxP95LatencyMs()) {
        return new Decision(
            Verdict.ABORT,
            String.format(
                Locale.ROOT,
                "P95 latency %.0f ms is above the %d ms limit",
                m.canaryP95Ms(),
                policy.maxP95LatencyMs()));
      }
      if (m.stableP95Ms() != null
          && m.stableP95Ms() > 0
          && m.canaryP95Ms() > MIN_LATENCY_FOR_RATIO_MS
          && m.canaryP95Ms() > m.stableP95Ms() * policy.latencyRatio()) {
        return new Decision(
            Verdict.ABORT,
            String.format(
                Locale.ROOT,
                "P95 latency %.0f ms is more than %.1f× the stable version's %.0f ms",
                m.canaryP95Ms(),
                policy.latencyRatio(),
                m.stableP95Ms()));
      }
    }
    if (m.canaryCpuPercentOfLimit() != null
        && m.canaryCpuPercentOfLimit() > policy.maxCpuPercent()) {
      return new Decision(
          Verdict.ABORT,
          String.format(
              Locale.ROOT,
              "CPU %.0f%% of its limit is above the %d%% limit",
              m.canaryCpuPercentOfLimit(),
              policy.maxCpuPercent()));
    }
    return new Decision(
        Verdict.PROMOTE,
        String.format(
            Locale.ROOT,
            "All gates passed: error rate %.1f%% ≤ %.1f%%, P95 %s ≤ %d ms, CPU %s ≤ %d%%,"
                + " %d requests in %d s",
            m.canaryErrorRatePercent(),
            policy.maxErrorRatePercent(),
            m.canaryP95Ms() == null ? "n/a" : Math.round(m.canaryP95Ms()) + " ms",
            policy.maxP95LatencyMs(),
            m.canaryCpuPercentOfLimit() == null
                ? "n/a"
                : Math.round(m.canaryCpuPercentOfLimit()) + "%",
            policy.maxCpuPercent(),
            Math.round(m.canaryRequests()),
            elapsedSeconds));
  }
}
