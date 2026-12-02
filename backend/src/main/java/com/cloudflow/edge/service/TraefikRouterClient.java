package com.cloudflow.edge.service;

import com.cloudflow.edge.config.EdgeProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Asks Traefik's API ({@code /api/http/services/<name>@http}) for the loaded weights. */
@Component
public class TraefikRouterClient implements EdgeRouterClient {

  private static final Duration TIMEOUT = Duration.ofSeconds(2);

  private final EdgeProperties properties;
  private final JsonMapper json;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

  public TraefikRouterClient(EdgeProperties properties, JsonMapper json) {
    this.properties = properties;
    this.json = json;
  }

  @Override
  public Optional<Map<String, Integer>> appliedWeights(String routeKey) {
    try {
      HttpResponse<String> response =
          http.send(
              HttpRequest.newBuilder(
                      URI.create(
                          properties.apiUrl().replaceAll("/+$", "")
                              + "/api/http/services/"
                              + routeKey
                              + "@http"))
                  .timeout(TIMEOUT)
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        return Optional.empty();
      }
      Map<String, Integer> weights = new LinkedHashMap<>();
      for (JsonNode service : json.readTree(response.body()).path("weighted").path("services")) {
        weights.put(
            service.path("name").asString().replace("@http", ""), service.path("weight").asInt(0));
      }
      return Optional.of(weights);
    } catch (Exception e) {
      if (e instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      return Optional.empty();
    }
  }
}
