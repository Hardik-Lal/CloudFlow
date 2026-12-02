package com.cloudflow.edge.service;

import com.cloudflow.deployment.dto.ActiveDeployment;
import com.cloudflow.deployment.engine.DeploymentEndpoints;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.edge.config.EdgeProperties;
import com.cloudflow.environment.domain.DeploymentSettings;
import com.cloudflow.environment.dto.EnvironmentSnapshot;
import com.cloudflow.environment.service.DeploymentConfigService;
import com.cloudflow.environment.service.EnvironmentLookupService;
import com.cloudflow.project.service.ProjectLookupService;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * One route per environment with a serving deployment. While a canary rollout runs, the route's
 * traffic is split between the stable and the canary version by the rollout's current weight.
 */
@Component
public class EnvironmentRoutes implements EdgeRouteContributor {

  private static final Logger log = LoggerFactory.getLogger(EnvironmentRoutes.class);

  private final DeploymentQueryService deployments;
  private final DeploymentEndpoints endpoints;
  private final DeploymentConfigService configs;
  private final EnvironmentLookupService environments;
  private final ProjectLookupService projects;
  private final EdgeProperties properties;
  private final ObjectProvider<TrafficSplitProvider> splits;

  public EnvironmentRoutes(
      DeploymentQueryService deployments,
      DeploymentEndpoints endpoints,
      DeploymentConfigService configs,
      EnvironmentLookupService environments,
      ProjectLookupService projects,
      EdgeProperties properties,
      ObjectProvider<TrafficSplitProvider> splits) {
    this.deployments = deployments;
    this.endpoints = endpoints;
    this.configs = configs;
    this.environments = environments;
    this.projects = projects;
    this.properties = properties;
    this.splits = splits;
  }

  @Override
  public List<EdgeRoute> routes() {
    List<EdgeRoute> routes = new ArrayList<>();
    for (ActiveDeployment active : deployments.allActive()) {
      try {
        route(active).ifPresent(routes::add);
      } catch (RuntimeException e) {
        log.warn("No edge route for environment {}: {}", active.environmentId(), e.getMessage());
      }
    }
    return routes;
  }

  /** Base URL of a running deployment, as the router reaches it. */
  public Optional<URI> baseUrl(ActiveDeployment deployment) {
    DeploymentSettings settings = configs.settings(deployment.environmentId());
    return Optional.ofNullable(
        endpoints.probeUrl(
            deployment.target(),
            deployment.containerName(),
            deployment.hostPort(),
            settings.containerPort(),
            ""));
  }

  private Optional<EdgeRoute> route(ActiveDeployment active) {
    Optional<URI> stable = baseUrl(active);
    if (stable.isEmpty()) {
      return Optional.empty();
    }
    EnvironmentSnapshot environment = environments.snapshot(active.environmentId());
    String host =
        EdgeNames.environmentHost(
            projects.snapshot(environment.projectId()).slug(),
            environment.type(),
            properties.domain());
    TrafficSplitProvider provider = splits.getIfAvailable();
    Optional<TrafficSplitProvider.TrafficSplit> split =
        provider == null ? Optional.empty() : provider.splitFor(active.environmentId());
    int canaryWeight = split.map(TrafficSplitProvider.TrafficSplit::canaryWeight).orElse(0);
    List<EdgeRoute.Backend> backends = new ArrayList<>();
    backends.add(
        new EdgeRoute.Backend(
            EdgeNames.stableService(active.environmentId()),
            stable.get().toString(),
            100 - canaryWeight));
    split.ifPresent(
        canary ->
            backends.add(
                new EdgeRoute.Backend(
                    EdgeNames.canaryService(active.environmentId()),
                    canary.canaryUrl().toString(),
                    canary.canaryWeight())));
    return Optional.of(
        new EdgeRoute(EdgeNames.environmentRoute(active.environmentId()), host, backends));
  }
}
