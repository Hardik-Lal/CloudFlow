package com.cloudflow.monitoring.prometheus;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Read-only PromQL queries. Implementations never throw for "no data": an empty result means the
 * series does not exist (yet). {@link PrometheusUnavailableException} means Prometheus could not
 * answer, which callers must treat differently from "the value is zero".
 */
public interface PrometheusClient {

  /** The single value of an instant query, or empty when the query returns no series. */
  Optional<Double> instant(String query);

  /** Points of a range query (the first series only). */
  List<Point> range(String query, Instant start, Instant end, Duration step);

  record Point(Instant time, double value) {}

  /** Prometheus is not configured, timed out, or answered with an error. */
  class PrometheusUnavailableException extends RuntimeException {
    public PrometheusUnavailableException(String message) {
      super(message);
    }

    public PrometheusUnavailableException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
