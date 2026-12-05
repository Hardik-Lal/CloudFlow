package com.cloudflow.canary.service;

import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.canary.repository.CanaryRolloutRepository;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.domain.DeploymentStatus;
import com.cloudflow.deployment.engine.DeploymentEndpoints;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.edge.service.TrafficSplitProvider;
import com.cloudflow.environment.service.DeploymentConfigService;
import java.net.URI;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Tells the edge router how much of an environment's traffic the running canary gets. */
@Component
public class CanaryTrafficSplit implements TrafficSplitProvider {

  private final CanaryRolloutRepository rollouts;
  private final DeploymentQueryService deployments;
  private final DeploymentEndpoints endpoints;
  private final DeploymentConfigService configs;

  public CanaryTrafficSplit(
      CanaryRolloutRepository rollouts,
      DeploymentQueryService deployments,
      DeploymentEndpoints endpoints,
      DeploymentConfigService configs) {
    this.rollouts = rollouts;
    this.deployments = deployments;
    this.endpoints = endpoints;
    this.configs = configs;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<TrafficSplit> splitFor(UUID environmentId) {
    return rollouts
        .findFirstByEnvironmentIdAndStatusIn(
            environmentId, EnumSet.of(RolloutStatus.PROGRESSING, RolloutStatus.PAUSED))
        .filter(rollout -> rollout.getCanaryWeight() > 0)
        .flatMap(rollout -> split(rollout, environmentId));
  }

  private Optional<TrafficSplit> split(CanaryRollout rollout, UUID environmentId) {
    Optional<Deployment> canary = deployments.find(rollout.getCanaryDeploymentId());
    if (canary.isEmpty() || canary.get().getStatus() != DeploymentStatus.CANARY) {
      return Optional.empty();
    }
    URI url =
        endpoints.probeUrl(
            canary.get().getTarget(),
            canary.get().getContainerName(),
            canary.get().getHostPort(),
            configs.settings(environmentId).containerPort(),
            "");
    return url == null
        ? Optional.empty()
        : Optional.of(new TrafficSplit(url, rollout.getCanaryWeight()));
  }
}
