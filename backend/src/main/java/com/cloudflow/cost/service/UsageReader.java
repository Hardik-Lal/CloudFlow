package com.cloudflow.cost.service;

import com.cloudflow.cost.config.CostProperties;
import com.cloudflow.monitoring.prometheus.PrometheusClient;
import com.cloudflow.monitoring.prometheus.PrometheusClient.PrometheusUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Reads usage history of an environment from the monitoring metrics stored in Prometheus. */
@Component
public class UsageReader {

  /** The monitoring collector samples every 15 s; Prometheus scrapes them every 15 s. */
  static final double SAMPLE_SECONDS = 15;

  private final PrometheusClient prometheus;
  private final CostProperties properties;
  private final Clock clock;

  public UsageReader(PrometheusClient prometheus, CostProperties properties, Clock clock) {
    this.prometheus = prometheus;
    this.properties = properties;
    this.clock = clock;
  }

  public Usage read(UUID environmentId) {
    Instant end = clock.instant();
    Instant start = end.minus(properties.usageWindow());
    String window = properties.usageWindow().toSeconds() + "s";
    String cpu = "cloudflow_app_cpu_usage_percent{environment_id=\"" + environmentId + "\"}";
    String memory = "cloudflow_app_memory_usage_bytes{environment_id=\"" + environmentId + "\"}";
    try {
      long samples =
          prometheus
              .instant("sum(count_over_time(" + cpu + "[" + window + "]))")
              .map(Double::longValue)
              .orElse(0L);
      if (samples == 0) {
        return Usage.missing(start, end, "No usage samples in Prometheus for this environment yet");
      }
      return new Usage(
          start,
          end,
          samples * SAMPLE_SECONDS / 3600,
          samples,
          value("avg_over_time(" + cpu + "[" + window + "])"),
          value("quantile_over_time(0.95, " + cpu + "[" + window + "])"),
          value("max_over_time(" + cpu + "[" + window + "])"),
          value("avg_over_time(" + memory + "[" + window + "])"),
          value("quantile_over_time(0.95, " + memory + "[" + window + "])"),
          value("max_over_time(" + memory + "[" + window + "])"),
          null);
    } catch (PrometheusUnavailableException e) {
      return Usage.missing(start, end, e.getMessage());
    }
  }

  /** CPU (% of a core) and memory (MB) over the last day, for the usage trend chart. */
  public Trend trend(UUID environmentId) {
    Instant end = clock.instant();
    Instant start = end.minus(Duration.ofHours(24));
    Duration step = Duration.ofMinutes(15);
    try {
      return new Trend(
          prometheus.range(
              "avg_over_time(cloudflow_app_cpu_usage_percent{environment_id=\""
                  + environmentId
                  + "\"}[15m])",
              start,
              end,
              step),
          prometheus
              .range(
                  "avg_over_time(cloudflow_app_memory_usage_bytes{environment_id=\""
                      + environmentId
                      + "\"}[15m])",
                  start,
                  end,
                  step)
              .stream()
              .map(p -> new PrometheusClient.Point(p.time(), p.value() / 1024 / 1024))
              .toList());
    } catch (PrometheusUnavailableException e) {
      return new Trend(List.of(), List.of());
    }
  }

  private Double value(String query) {
    return prometheus.instant("max(" + query + ")").orElse(null);
  }

  public record Trend(
      List<PrometheusClient.Point> cpuPercent, List<PrometheusClient.Point> memoryMb) {}
}
