package com.cloudflow.canary.domain;

/** The gates one rollout is judged by (stored with the rollout, so history stays explainable). */
public record CanaryPolicy(
    long observationSeconds,
    int minRequests,
    double maxErrorRatePercent,
    int maxP95LatencyMs,
    double latencyRatio,
    int maxCpuPercent) {}
