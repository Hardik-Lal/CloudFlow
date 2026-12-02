package com.cloudflow.monitoring.prometheus;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the Prometheus HTTP API ({@code /api/v1/query} and {@code /api/v1/query_range}). */
@Component
public class HttpPrometheusClient implements PrometheusClient {

  private final PrometheusProperties properties;
  private final JsonMapper json;
  private final HttpClient http;

  public HttpPrometheusClient(PrometheusProperties properties, JsonMapper json) {
    this.properties = properties;
    this.json = json;
    this.http = HttpClient.newBuilder().connectTimeout(properties.timeout()).build();
  }

  @Override
  public Optional<Double> instant(String query) {
    JsonNode result = call("/api/v1/query?query=" + encode(query));
    for (JsonNode series : result) {
      double value = parse(series.path("value").path(1).asString());
      return Double.isNaN(value) ? Optional.empty() : Optional.of(value);
    }
    return Optional.empty();
  }

  @Override
  public List<Point> range(String query, Instant start, Instant end, Duration step) {
    JsonNode result =
        call(
            "/api/v1/query_range?query="
                + encode(query)
                + "&start="
                + start.getEpochSecond()
                + "&end="
                + end.getEpochSecond()
                + "&step="
                + Math.max(step.toSeconds(), 1));
    List<Point> points = new ArrayList<>();
    for (JsonNode series : result) {
      for (JsonNode value : series.path("values")) {
        double parsed = parse(value.path(1).asString());
        if (!Double.isNaN(parsed)) {
          points.add(new Point(Instant.ofEpochSecond(value.path(0).asLong()), parsed));
        }
      }
      break;
    }
    return points;
  }

  private JsonNode call(String pathAndQuery) {
    if (!properties.enabled()) {
      throw new PrometheusUnavailableException("Prometheus is not configured");
    }
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(properties.url().replaceAll("/+$", "") + pathAndQuery))
            .timeout(properties.timeout())
            .GET()
            .build();
    try {
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        throw new PrometheusUnavailableException(
            "Prometheus answered HTTP " + response.statusCode());
      }
      JsonNode body = json.readTree(response.body());
      if (!"success".equals(body.path("status").asString())) {
        throw new PrometheusUnavailableException(
            "Prometheus query failed: " + body.path("error").asString());
      }
      return body.path("data").path("result");
    } catch (IOException | JacksonException e) {
      throw new PrometheusUnavailableException("Prometheus is unreachable: " + e.getMessage(), e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new PrometheusUnavailableException("Interrupted while querying Prometheus", e);
    }
  }

  private static double parse(String value) {
    try {
      return Double.parseDouble(value);
    } catch (NumberFormatException | NullPointerException e) {
      return Double.NaN;
    }
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
