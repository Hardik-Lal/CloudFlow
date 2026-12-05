package com.cloudflow.canary.service;

import com.cloudflow.canary.config.CanaryProperties;
import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.canary.repository.CanaryRolloutRepository;
import com.cloudflow.edge.config.EdgeProperties;
import com.cloudflow.edge.service.EdgeNames;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.EnumSet;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Optional demo traffic: when a rollout asks for it, a few requests per second go through the edge
 * router to the environment, so the gates have a sample even without real users. The UI labels such
 * rollouts as using synthetic traffic.
 */
@Component
public class CanaryTrafficGenerator {

  private final CanaryRolloutRepository rollouts;
  private final CanaryProperties properties;
  private final EdgeProperties edge;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  public CanaryTrafficGenerator(
      CanaryRolloutRepository rollouts, CanaryProperties properties, EdgeProperties edge) {
    this.rollouts = rollouts;
    this.properties = properties;
    this.edge = edge;
  }

  @Scheduled(fixedRate = 1000, initialDelayString = "${cloudflow.canary.initial-delay:20s}")
  public void send() {
    if (!edge.enabled() || properties.syntheticRequestsPerSecond() == 0) {
      return;
    }
    for (CanaryRollout rollout :
        rollouts.findAllByStatusIn(EnumSet.of(RolloutStatus.PROGRESSING))) {
      if (!rollout.isSyntheticTraffic()) {
        continue;
      }
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(edge.internalUrl().replaceAll("/+$", "") + "/"))
              .header(
                  EdgeNames.ROUTE_HEADER, EdgeNames.environmentRoute(rollout.getEnvironmentId()))
              .header("User-Agent", "cloudflow-canary-synthetic")
              .timeout(Duration.ofSeconds(3))
              .GET()
              .build();
      for (int i = 0; i < properties.syntheticRequestsPerSecond(); i++) {
        http.sendAsync(request, HttpResponse.BodyHandlers.discarding());
      }
    }
  }
}
