package com.cloudflow.autoscaling.service;

import com.cloudflow.deployment.domain.DeploymentStatus;
import com.cloudflow.deployment.service.DeploymentStatusChangedEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Keeps HPAs in step with deployments and records scaling history: polls every enabled policy and
 * re-targets the HPA as soon as a new deployment of the environment goes live.
 */
@Component
public class AutoscalingSync {

  private static final Logger log = LoggerFactory.getLogger(AutoscalingSync.class);

  private final AutoscalingService autoscaling;

  public AutoscalingSync(AutoscalingService autoscaling) {
    this.autoscaling = autoscaling;
  }

  @Scheduled(
      fixedDelayString = "${cloudflow.autoscaling.sync-interval:15s}",
      initialDelayString = "${cloudflow.autoscaling.initial-delay:20s}")
  public void syncAll() {
    for (UUID policyId : autoscaling.enabledPolicyIds()) {
      try {
        autoscaling.sync(policyId);
      } catch (RuntimeException e) {
        log.warn("Autoscaling sync failed for policy {}", policyId, e);
      }
    }
  }

  @TransactionalEventListener(fallbackExecution = true)
  public void onDeployment(DeploymentStatusChangedEvent event) {
    if (event.status() != DeploymentStatus.SUCCEEDED) {
      return;
    }
    try {
      autoscaling.policyIdFor(event.environmentId()).ifPresent(autoscaling::sync);
    } catch (RuntimeException e) {
      log.warn("Could not re-target autoscaling of {}", event.environmentId(), e);
    }
  }
}
