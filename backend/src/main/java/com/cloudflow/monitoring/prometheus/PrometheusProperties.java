package com.cloudflow.monitoring.prometheus;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Where CloudFlow reads metrics history (canary gates, cost usage).
 *
 * @param url Prometheus base URL; empty disables queries (features then report missing metrics)
 * @param timeout per-query timeout, so a slow Prometheus never blocks a rollout decision
 */
@Validated
@ConfigurationProperties("cloudflow.prometheus")
public record PrometheusProperties(
    @DefaultValue("") String url, @DefaultValue("3s") @NotNull Duration timeout) {

  public boolean enabled() {
    return url != null && !url.isBlank();
  }
}
