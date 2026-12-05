package com.cloudflow.cost.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Modeled cost estimates. Every value here is an assumption the dashboard discloses.
 *
 * @param provider pricing catalog provider used for estimates
 * @param region pricing catalog region
 * @param hoursPerMonth billable hours in a month (730 = 24 × 365 / 12)
 * @param usageWindow how much metrics history usage is read from
 * @param minObservationHours usage history a right-sizing recommendation needs
 * @param defaultCpu vCPU assumed when an environment sets no CPU limit
 * @param defaultMemoryMb memory assumed when an environment sets no memory limit
 * @param dockerVolumeGb storage assumed for a Docker data volume (its size is not fixed)
 * @param cpuLowPercent P95 CPU below this share of the allocation suggests right-sizing
 * @param memoryLowPercent P95 memory below this share of the allocation suggests right-sizing
 * @param previewIdle a preview without activity for this long is suggested for cleanup
 * @param recalculateInterval how often estimates are recalculated
 */
@Validated
@ConfigurationProperties("cloudflow.cost")
public record CostProperties(
    @DefaultValue("AWS") @NotBlank String provider,
    @DefaultValue("us-east-1") @NotBlank String region,
    @DefaultValue("730") @Min(1) int hoursPerMonth,
    @DefaultValue("7d") @NotNull Duration usageWindow,
    @DefaultValue("24") @Min(0) int minObservationHours,
    @DefaultValue("0.25") @DecimalMin("0.01") BigDecimal defaultCpu,
    @DefaultValue("512") @Min(16) int defaultMemoryMb,
    @DefaultValue("1") @Min(0) int dockerVolumeGb,
    @DefaultValue("20") @Min(1) int cpuLowPercent,
    @DefaultValue("25") @Min(1) int memoryLowPercent,
    @DefaultValue("24h") @NotNull Duration previewIdle,
    @DefaultValue("1h") @NotNull Duration recalculateInterval) {}
