package com.cloudflow.canary.service;

import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.ContainerState;
import com.cloudflow.deployment.engine.ContainerStats;
import com.cloudflow.edge.service.EdgeNames;
import com.cloudflow.environment.service.DeploymentConfigService;
import com.cloudflow.monitoring.prometheus.PrometheusClient;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Collects one stage's measurement: router metrics from Prometheus, CPU from the runtime. */
@Component
public class CanaryMetrics {

  private final PrometheusClient prometheus;
  private final ContainerRuntime runtime;
  private final DeploymentConfigService configs;

  public CanaryMetrics(
      PrometheusClient prometheus, ContainerRuntime runtime, DeploymentConfigService configs) {
    this.prometheus = prometheus;
    this.runtime = runtime;
    this.configs = configs;
  }

  /**
   * @throws PrometheusClient.PrometheusUnavailableException when Prometheus cannot answer
   */
  public CanaryMeasurement measure(UUID environmentId, Deployment canary, long windowSeconds) {
    long window = Math.max(windowSeconds, 1);
    String canaryService = EdgeNames.metricLabel(EdgeNames.canaryService(environmentId));
    String stableService = EdgeNames.metricLabel(EdgeNames.stableService(environmentId));

    ContainerState state =
        canary.getContainerId() == null
            ? ContainerState.missing()
            : runtime.inspect(canary.getContainerId());
    Double cpu = null;
    if (state.running()) {
      Optional<ContainerStats> stats = runtime.stats(canary.getContainerId());
      BigDecimal limit = configs.settings(environmentId).cpuLimit();
      if (stats.isPresent()) {
        double cores = limit == null ? 1.0 : limit.doubleValue();
        cpu = stats.get().cpuPercent() / Math.max(cores, 0.01);
      }
    }
    return new CanaryMeasurement(
        window,
        count(canaryService, window, false),
        count(canaryService, window, true),
        p95(canaryService, window),
        count(stableService, window, false),
        count(stableService, window, true),
        p95(stableService, window),
        cpu,
        state.exists() && state.running(),
        state.restartCount());
  }

  private double count(String service, long window, boolean errorsOnly) {
    String selector = "service=\"" + service + "\"" + (errorsOnly ? ",code=~\"5..\"" : "");
    return prometheus
        .instant("sum(increase(traefik_service_requests_total{" + selector + "}[" + window + "s]))")
        .orElse(0.0);
  }

  private Double p95(String service, long window) {
    return prometheus
        .instant(
            "histogram_quantile(0.95, sum by (le) (rate(traefik_service_request_duration_seconds_bucket{service=\""
                + service
                + "\"}["
                + window
                + "s])))")
        .filter(seconds -> !seconds.isNaN() && !seconds.isInfinite())
        .map(seconds -> seconds * 1000)
        .orElse(null);
  }
}
