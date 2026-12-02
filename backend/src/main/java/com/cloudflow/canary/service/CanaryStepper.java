package com.cloudflow.canary.service;

import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.canary.config.CanaryProperties;
import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.CanaryRolloutStage;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.canary.domain.StageDecision;
import com.cloudflow.canary.repository.CanaryRolloutRepository;
import com.cloudflow.canary.repository.CanaryRolloutStageRepository;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.domain.DeploymentStatus;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.deployment.service.DeploymentStateService;
import com.cloudflow.edge.service.EdgeNames;
import com.cloudflow.edge.service.EdgeRouterClient;
import com.cloudflow.monitoring.prometheus.PrometheusClient.PrometheusUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Advances one rollout by one step: waits for the canary to be healthy, enters each traffic stage,
 * verifies the router applied the weight, measures, and promotes, pauses or aborts. Each step is
 * its own transaction; container changes happen after commit.
 */
@Component
public class CanaryStepper {

  private static final Logger log = LoggerFactory.getLogger(CanaryStepper.class);
  private static final String SYSTEM_ACTOR = "cloudflow-canary";
  private static final int EVIDENCE_LOG_LINES = 30;

  private final CanaryRolloutRepository rollouts;
  private final CanaryRolloutStageRepository stages;
  private final DeploymentQueryService deployments;
  private final DeploymentStateService deploymentState;
  private final ContainerRuntime runtime;
  private final CanaryMetrics metrics;
  private final EdgeRouterClient router;
  private final CanaryProperties properties;
  private final AuditLogger audit;
  private final Clock clock;

  private final Map<UUID, Integer> metricsFailures = new ConcurrentHashMap<>();
  private final Map<UUID, Integer> routingFailures = new ConcurrentHashMap<>();

  public CanaryStepper(
      CanaryRolloutRepository rollouts,
      CanaryRolloutStageRepository stages,
      DeploymentQueryService deployments,
      DeploymentStateService deploymentState,
      ContainerRuntime runtime,
      CanaryMetrics metrics,
      EdgeRouterClient router,
      CanaryProperties properties,
      AuditLogger audit,
      Clock clock) {
    this.rollouts = rollouts;
    this.stages = stages;
    this.deployments = deployments;
    this.deploymentState = deploymentState;
    this.runtime = runtime;
    this.metrics = metrics;
    this.router = router;
    this.properties = properties;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional
  public void step(UUID rolloutId) {
    CanaryRollout rollout = rollouts.findById(rolloutId).orElse(null);
    if (rollout == null || !rollout.getStatus().isActive()) {
      return;
    }
    Deployment canary = deployments.find(rollout.getCanaryDeploymentId()).orElse(null);
    Deployment stable = deployments.find(rollout.getStableDeploymentId()).orElse(null);
    if (canary == null || stable == null || !stable.isActive()) {
      abort(rollout, RolloutStatus.FAILED, null, "The stable deployment is no longer serving");
      return;
    }
    switch (rollout.getStatus()) {
      case STARTING -> starting(rollout, canary);
      case PROGRESSING -> progressing(rollout, canary);
      default -> {
        // PAUSED: weights stay as they are until a person resumes or rolls back.
      }
    }
  }

  private void starting(CanaryRollout rollout, Deployment canary) {
    if (canary.getStatus() == DeploymentStatus.CANARY) {
      enterStage(rollout, 1);
    } else if (!canary.getStatus().isInProgress()) {
      abort(
          rollout,
          RolloutStatus.FAILED,
          null,
          "The canary deployment did not start: "
              + (canary.getFailureReason() == null
                  ? canary.getStatus().name()
                  : canary.getFailureReason()));
    }
  }

  private void enterStage(CanaryRollout rollout, int number) {
    int weight = rollout.enterStage(number);
    Instant observeFrom = clock.instant().plus(properties.routingSettle());
    stages.save(new CanaryRolloutStage(rollout.getId(), number, weight, observeFrom));
    routingFailures.remove(rollout.getId());
    record(
        rollout,
        number == 1 ? AuditAction.CANARY_STARTED : AuditAction.CANARY_PROMOTED,
        Map.of("stage", String.valueOf(number), "canaryWeight", String.valueOf(weight)));
  }

  private void progressing(CanaryRollout rollout, Deployment canary) {
    if (canary.getStatus() != DeploymentStatus.CANARY) {
      abort(
          rollout,
          RolloutStatus.FAILED,
          null,
          "The canary deployment stopped (" + canary.getStatus() + ")");
      return;
    }
    CanaryRolloutStage stage =
        stages
            .findByRolloutIdAndStageNumber(rollout.getId(), rollout.getCurrentStage())
            .orElseThrow();
    Instant now = clock.instant();
    if (now.isBefore(stage.getObservationStartedAt())) {
      return; // the router is still loading the new weights
    }
    if (!routingApplied(rollout, stage)) {
      return;
    }
    long elapsed = Duration.between(stage.getObservationStartedAt(), now).toSeconds();
    CanaryMeasurement measurement;
    try {
      measurement = metrics.measure(rollout.getEnvironmentId(), canary, elapsed);
      metricsFailures.remove(rollout.getId());
    } catch (PrometheusUnavailableException e) {
      int failures = metricsFailures.merge(rollout.getId(), 1, Integer::sum);
      stage.observe(stage.getMetricsJson(), "Metrics unavailable: " + e.getMessage());
      if (failures >= properties.metricsFailureLimit()) {
        metricsFailures.remove(rollout.getId());
        pause(
            rollout,
            stage,
            null,
            "Paused: metrics unavailable "
                + failures
                + " times in a row ("
                + e.getMessage()
                + "); no promotion without evidence");
      }
      return;
    }
    CanaryGate.Decision decision =
        CanaryGate.evaluate(measurement, rollout.getPolicy(), elapsed, properties.maxWaitFactor());
    Map<String, Object> evidence = measurement.toMap();
    switch (decision.verdict()) {
      case WAIT -> stage.observe(evidence, decision.reason());
      case PAUSE -> {
        stage.observe(evidence, decision.reason());
        pause(rollout, stage, null, decision.reason());
      }
      case ABORT -> {
        evidence.put("canaryLogTail", logTail(canary));
        stage.decide(StageDecision.ABORTED, decision.reason(), evidence, null, now);
        abort(rollout, RolloutStatus.FAILED, null, decision.reason());
      }
      case PROMOTE -> {
        if (rollout.isLastStage()) {
          stage.decide(StageDecision.COMPLETED, decision.reason(), evidence, null, now);
          complete(rollout, canary);
        } else {
          stage.decide(StageDecision.PROMOTED, decision.reason(), evidence, null, now);
          enterStage(rollout, rollout.getCurrentStage() + 1);
        }
      }
    }
  }

  /** Whether the router serves the stage's weights; aborts after repeated mismatches. */
  private boolean routingApplied(CanaryRollout rollout, CanaryRolloutStage stage) {
    String stable = EdgeNames.stableService(rollout.getEnvironmentId());
    String canary = EdgeNames.canaryService(rollout.getEnvironmentId());
    Optional<Map<String, Integer>> applied =
        router.appliedWeights(EdgeNames.environmentRoute(rollout.getEnvironmentId()));
    boolean matches =
        applied.isPresent()
            && applied.get().getOrDefault(canary, -1) == stage.getCanaryWeight()
            && applied.get().getOrDefault(stable, -1) == stage.getStableWeight();
    if (matches) {
      routingFailures.remove(rollout.getId());
      return true;
    }
    int failures = routingFailures.merge(rollout.getId(), 1, Integer::sum);
    String seen = applied.map(Map::toString).orElse("no answer from the edge router");
    stage.observe(
        stage.getMetricsJson(),
        "Waiting for the edge router to apply "
            + stage.getCanaryWeight()
            + "% (router reports "
            + seen
            + ")");
    if (failures >= properties.routingFailureLimit()) {
      routingFailures.remove(rollout.getId());
      stage.decide(
          StageDecision.ABORTED,
          "Routing update failed: the edge router did not apply the canary weight",
          null,
          null,
          clock.instant());
      abort(
          rollout,
          RolloutStatus.FAILED,
          null,
          "Routing update failed: the edge router did not apply "
              + stage.getCanaryWeight()
              + "% (router reports "
              + seen
              + ")");
      return false;
    }
    return false;
  }

  private void complete(CanaryRollout rollout, Deployment canary) {
    Optional<String> stableContainer = deploymentState.promoteCanary(canary.getId());
    rollout.succeed(clock.instant());
    record(rollout, AuditAction.CANARY_SUCCEEDED, Map.of("canaryWeight", "100"));
    // The previous stable version kept serving until now; retire it after commit.
    stableContainer.ifPresent(id -> afterCommit(() -> removeQuietly(id)));
  }

  /** Pauses the rollout: weights stay, no automatic decisions until resumed. */
  void pause(CanaryRollout rollout, CanaryRolloutStage stage, UUID by, String reason) {
    rollout.pause(by, reason);
    if (stage != null) {
      stage.decide(StageDecision.PAUSED, reason, null, by, clock.instant());
    }
    record(rollout, AuditAction.CANARY_PAUSED, Map.of("reason", truncate(reason)), by);
  }

  /** All traffic back to stable; the canary is stopped and marked failed. */
  void abort(CanaryRollout rollout, RolloutStatus end, UUID by, String reason) {
    rollout.abort(end, by, reason, clock.instant());
    metricsFailures.remove(rollout.getId());
    routingFailures.remove(rollout.getId());
    Optional<Deployment> canary = deployments.find(rollout.getCanaryDeploymentId());
    String containerId = canary.map(Deployment::getContainerId).orElse(null);
    deploymentState.fail(rollout.getCanaryDeploymentId(), "Canary rollout stopped: " + reason);
    record(rollout, AuditAction.CANARY_ABORTED, Map.of("reason", truncate(reason)), by);
    if (containerId != null) {
      afterCommit(() -> removeQuietly(containerId));
    }
  }

  private List<String> logTail(Deployment canary) {
    if (canary.getContainerId() == null) {
      return List.of();
    }
    try {
      return runtime.tailLogs(canary.getContainerId(), EVIDENCE_LOG_LINES);
    } catch (RuntimeException e) {
      return List.of();
    }
  }

  private void record(CanaryRollout rollout, AuditAction action, Map<String, String> details) {
    record(rollout, action, details, null);
  }

  private void record(
      CanaryRollout rollout, AuditAction action, Map<String, String> details, UUID by) {
    Map<String, String> all = new LinkedHashMap<>();
    all.put("environmentId", rollout.getEnvironmentId().toString());
    all.put("canaryDeploymentId", rollout.getCanaryDeploymentId().toString());
    all.putAll(details);
    if (by != null) {
      audit.record(rollout.getOrganizationId(), by, action, "canary_rollout", rollout.getId(), all);
    } else {
      audit.recordWithUsername(
          rollout.getOrganizationId(),
          null,
          SYSTEM_ACTOR,
          action,
          "canary_rollout",
          rollout.getId(),
          all);
    }
  }

  private void removeQuietly(String containerId) {
    try {
      runtime.remove(containerId);
    } catch (RuntimeException e) {
      log.warn("Could not remove container {}", containerId, e);
    }
  }

  private static void afterCommit(Runnable action) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              action.run();
            }
          });
    } else {
      action.run();
    }
  }

  private static String truncate(String value) {
    return value == null || value.length() <= 300 ? String.valueOf(value) : value.substring(0, 300);
  }
}
