package com.cloudflow.preview.service;

import com.cloudflow.deployment.engine.DeploymentEndpoints;
import com.cloudflow.edge.config.EdgeProperties;
import com.cloudflow.edge.service.EdgeNames;
import com.cloudflow.edge.service.EdgeRoute;
import com.cloudflow.edge.service.EdgeRouteContributor;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.repository.PreviewEnvironmentRepository;
import com.cloudflow.project.service.ProjectLookupService;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Publishes each serving preview under its own host name, e.g. {@code pr-12-shop.localhost}. */
@Component
public class PreviewRoutes implements EdgeRouteContributor {

  private final PreviewEnvironmentRepository repository;
  private final ProjectLookupService projects;
  private final DeploymentEndpoints endpoints;
  private final EdgeProperties edge;

  public PreviewRoutes(
      PreviewEnvironmentRepository repository,
      ProjectLookupService projects,
      DeploymentEndpoints endpoints,
      EdgeProperties edge) {
    this.repository = repository;
    this.projects = projects;
    this.endpoints = endpoints;
    this.edge = edge;
  }

  @Override
  @Transactional(readOnly = true)
  public List<EdgeRoute> routes() {
    List<EdgeRoute> routes = new ArrayList<>();
    for (PreviewEnvironment preview : repository.findAllByStatusNot(PreviewStatus.DELETED)) {
      if (preview.getWorkloadName() == null
          || preview.getContainerPort() == null
          || preview.getStatus() == PreviewStatus.CLEANING) {
        continue;
      }
      URI url =
          endpoints.probeUrl(
              preview.getTarget(),
              preview.getWorkloadName(),
              preview.getHostPort(),
              preview.getContainerPort(),
              "");
      if (url == null) {
        continue;
      }
      String key = EdgeNames.previewRoute(preview.getId());
      routes.add(
          new EdgeRoute(
              key,
              EdgeNames.previewHost(
                  preview.getPullRequestNumber(),
                  projects.snapshot(preview.getProjectId()).slug(),
                  edge.domain()),
              List.of(new EdgeRoute.Backend(key + "-app", url.toString(), 100))));
    }
    return routes;
  }
}
