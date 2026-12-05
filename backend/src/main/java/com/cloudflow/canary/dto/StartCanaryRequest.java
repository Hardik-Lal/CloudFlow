package com.cloudflow.canary.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Starts a canary of the environment's branch head (or {@code commitSha}). Every policy value is
 * optional and defaults to the installation's settings.
 *
 * @param extraVariables non-secret variables for the canary only (e.g. {@code FAIL_RATE} to show an
 *     automatic rollback)
 * @param syntheticTraffic send demo requests through the router during the rollout
 */
public record StartCanaryRequest(
    @Pattern(regexp = "^[0-9a-f]{7,40}$", message = "must be a commit SHA") String commitSha,
    @Size(min = 1, max = 5) List<@Min(1) @Max(100) Integer> stages,
    @Min(10) @Max(3600) Integer observationSeconds,
    @Min(1) @Max(100_000) Integer minRequests,
    @DecimalMin("0.0") @DecimalMax("100.0") Double maxErrorRatePercent,
    @Min(1) @Max(60_000) Integer maxP95LatencyMs,
    @Min(1) @Max(100) Integer maxCpuPercent,
    @Size(max = 10) Map<String, @Size(max = 200) String> extraVariables,
    Boolean syntheticTraffic) {}
