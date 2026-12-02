package com.cloudflow.preview.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Pull request preview environments.
 *
 * @param enabled whether pull requests get previews
 * @param ttl a preview without activity (new commits, redeploys) for this long is removed
 * @param maxActivePerProject previews that may exist at once per project
 * @param cleanupInterval how often expired and orphaned previews are looked for
 * @param network Docker network of preview containers, separate from the environments' network
 * @param cpuLimit CPU cap of a preview container (cores)
 * @param memoryLimitMb memory cap of a preview container
 * @param quotaCpu total CPU of a preview namespace (Kubernetes)
 * @param quotaMemory total memory of a preview namespace (Kubernetes)
 * @param quotaPods pods allowed in a preview namespace (Kubernetes)
 */
@Validated
@ConfigurationProperties("cloudflow.preview")
public record PreviewProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("48h") @NotNull Duration ttl,
    @DefaultValue("5") @Min(1) int maxActivePerProject,
    @DefaultValue("5m") @NotNull Duration cleanupInterval,
    @DefaultValue("cloudflow-previews") @NotBlank String network,
    @DefaultValue("0.50") @NotNull BigDecimal cpuLimit,
    @DefaultValue("256") @Min(64) int memoryLimitMb,
    @DefaultValue("1") @NotBlank String quotaCpu,
    @DefaultValue("1Gi") @NotBlank String quotaMemory,
    @DefaultValue("4") @Min(1) int quotaPods) {}
