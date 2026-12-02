package com.cloudflow.canary.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Canary rollout defaults; a rollout can tighten or relax them when it starts.
 *
 * @param evaluationInterval how often running rollouts are evaluated
 * @param stages canary traffic percentages, ending at 100
 * @param observation how long each stage is observed before deciding
 * @param minRequests canary requests needed in a stage before a decision (no promotion on a tiny
 *     sample)
 * @param maxErrorRatePercent HTTP 5xx share of canary requests that aborts the rollout
 * @param maxP95LatencyMs canary P95 latency that aborts the rollout
 * @param latencyRatio canary P95 may be at most this multiple of the stable P95
 * @param maxCpuPercent canary CPU, as a share of its CPU limit, that aborts the rollout
 * @param maxWaitFactor a stage that still lacks traffic after this many observation windows is
 *     paused for a person to decide
 * @param metricsFailureLimit consecutive Prometheus failures before the rollout is paused
 * @param routingSettle time the edge router gets to load a weight change before observing
 * @param routingFailureLimit evaluations in a row where the router has not applied the weight
 *     before the rollout is aborted
 * @param syntheticRequestsPerSecond demo traffic sent through the router when a rollout asks for it
 */
@Validated
@ConfigurationProperties("cloudflow.canary")
public record CanaryProperties(
    @DefaultValue("5s") @NotNull Duration evaluationInterval,
    @DefaultValue({"10", "50", "100"}) @NotEmpty List<Integer> stages,
    @DefaultValue("60s") @NotNull Duration observation,
    @DefaultValue("20") @Min(1) int minRequests,
    @DefaultValue("2.0") @DecimalMin("0.0") double maxErrorRatePercent,
    @DefaultValue("500") @Min(1) int maxP95LatencyMs,
    @DefaultValue("2.0") @DecimalMin("1.0") double latencyRatio,
    @DefaultValue("80") @Min(1) int maxCpuPercent,
    @DefaultValue("5") @Min(1) int maxWaitFactor,
    @DefaultValue("3") @Min(1) int metricsFailureLimit,
    @DefaultValue("5s") @NotNull Duration routingSettle,
    @DefaultValue("6") @Min(1) int routingFailureLimit,
    @DefaultValue("4") @Min(0) int syntheticRequestsPerSecond) {}
