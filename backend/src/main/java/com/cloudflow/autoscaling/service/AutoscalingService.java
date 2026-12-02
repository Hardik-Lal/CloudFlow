package com.cloudflow.autoscaling.service;

import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.autoscaling.domain.AutoscalingPolicy;
import com.cloudflow.autoscaling.domain.ScalingEvent;
import com.cloudflow.autoscaling.domain.ScalingEventSource;
import com.cloudflow.autoscaling.domain.SyncStatus;
import com.cloudflow.autoscaling.dto.AutoscalingResponse;
import com.cloudflow.autoscaling.dto.ScalingEventResponse;
import com.cloudflow.autoscaling.dto.UpdateAutoscalingRequest;
import com.cloudflow.autoscaling.kubernetes.HpaOperations;
import com.cloudflow.autoscaling.kubernetes.HpaStatus;
import com.cloudflow.autoscaling.repository.AutoscalingPolicyRepository;
import com.cloudflow.autoscaling.repository.ScalingEventRepository;
import com.cloudflow.common.exception.ConflictException;
import com.cloudflow.common.exception.InvalidRequestException;
import com.cloudflow.common.exception.UnprocessableException;
import com.cloudflow.deployment.dto.ActiveDeployment;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.environment.dto.EnvironmentRef;
import com.cloudflow.environment.dto.EnvironmentSnapshot;
import com.cloudflow.environment.service.DeploymentConfigService;
import com.cloudflow.environment.service.EnvironmentAccessService;
import com.cloudflow.environment.service.EnvironmentLookupService;
import com.cloudflow.organization.domain.Permission;
import com.cloudflow.project.service.ProjectAccessService;
import io.fabric8.kubernetes.client.KubernetesClientException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Autoscaling policies. CloudFlow stores the policy and keeps one HPA per environment pointed at
 * the environment's current Kubernetes Deployment (every CloudFlow deployment creates a new one, so
 * the HPA is re-targeted after each deployment). Kubernetes does the scaling.
 *
 * <p>Changing a policy needs the deploy permission of the environment; in Production that is {@code
 * DEPLOYMENT_TRIGGER_PRODUCTION} (Owner/Admin), the approval policy for production scaling.
 */
@Service
public class AutoscalingService {

  private final AutoscalingPolicyRepository policies;
  private final ScalingEventRepository events;
  private final EnvironmentAccessService environmentAccess;
  private final EnvironmentLookupService environments;
  private final ProjectAccessService projectAccess;
  private final DeploymentConfigService configs;
  private final DeploymentQueryService deployments;
  private final ObjectProvider<HpaOperations> hpa;
  private final AuditLogger audit;
  private final Clock clock;

  public AutoscalingService(
      AutoscalingPolicyRepository policies,
      ScalingEventRepository events,
      EnvironmentAccessService environmentAccess,
      EnvironmentLookupService environments,
      ProjectAccessService projectAccess,
      DeploymentConfigService configs,
      DeploymentQueryService deployments,
      ObjectProvider<HpaOperations> hpa,
      AuditLogger audit,
      Clock clock) {
    this.policies = policies;
    this.events = events;
    this.environmentAccess = environmentAccess;
    this.environments = environments;
    this.projectAccess = projectAccess;
    this.configs = configs;
    this.deployments = deployments;
    this.hpa = hpa;
    this.audit = audit;
    this.clock = clock;
  }

  /** Name of the environment's HPA object. */
  static String hpaName(UUID environmentId) {
    return "cf-hpa-" + environmentId;
  }

  @Transactional(readOnly = true)
  public AutoscalingResponse get(UUID environmentId, UUID userId) {
    environmentAccess.require(
        environmentId, userId, Permission.DEPLOYMENT_READ, Permission.DEPLOYMENT_READ);
    return toResponse(environments.snapshot(environmentId));
  }

  @Transactional(readOnly = true)
  public List<AutoscalingResponse> listForProject(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_READ);
    return environments.forProject(projectId).stream().map(this::toResponse).toList();
  }

  @Transactional(readOnly = true)
  public List<ScalingEventResponse> events(UUID environmentId, UUID userId) {
    environmentAccess.require(
        environmentId, userId, Permission.DEPLOYMENT_READ, Permission.DEPLOYMENT_READ);
    return events.findTop100ByEnvironmentIdOrderByObservedAtDesc(environmentId).stream()
        .map(ScalingEventResponse::from)
        .toList();
  }

  @Transactional
  public AutoscalingResponse update(
      UUID environmentId, UUID userId, UpdateAutoscalingRequest request) {
    EnvironmentRef environment = requireChange(environmentId, userId);
    if (request.maxReplicas() < request.minReplicas()) {
      throw new InvalidRequestException(
          "maxReplicas", "Must be at least the minimum number of replicas");
    }
    unavailableReason(environmentId)
        .ifPresent(
            reason -> {
              throw new UnprocessableException(
                  reason, List.of(new UnprocessableException.FieldIssue("target", reason)));
            });
    AutoscalingPolicy policy =
        policies
            .findByEnvironmentId(environmentId)
            .orElseGet(
                () ->
                    new AutoscalingPolicy(
                        environment.organizationId(), environment.projectId(), environmentId));
    Integer previousMin = policy.getId() == null ? null : policy.getMinReplicas();
    policy.configure(
        request.minReplicas(),
        request.maxReplicas(),
        request.cpuTargetPercent(),
        request.memoryTargetPercent(),
        userId);
    policy = policies.save(policy);
    apply(policy);
    events.save(
        new ScalingEvent(
            policy.getId(),
            environmentId,
            previousMin,
            request.minReplicas(),
            policy.getCurrentReplicas(),
            null,
            clock.instant(),
            "Policy set: "
                + request.minReplicas()
                + "–"
                + request.maxReplicas()
                + " replicas at "
                + request.cpuTargetPercent()
                + "% CPU"
                + (request.memoryTargetPercent() == null
                    ? ""
                    : ", " + request.memoryTargetPercent() + "% memory"),
            ScalingEventSource.POLICY));
    Map<String, String> details = new LinkedHashMap<>();
    details.put("environment", environment.type().name());
    details.put("minReplicas", String.valueOf(request.minReplicas()));
    details.put("maxReplicas", String.valueOf(request.maxReplicas()));
    details.put("cpuTargetPercent", String.valueOf(request.cpuTargetPercent()));
    details.put("syncStatus", policy.getSyncStatus().name());
    audit.record(
        environment.organizationId(),
        userId,
        AuditAction.AUTOSCALING_UPDATED,
        "environment",
        environmentId,
        details);
    return toResponse(environments.snapshot(environmentId));
  }

  /** Removes the HPA and returns the workload to one replica. */
  @Transactional
  public AutoscalingResponse disable(UUID environmentId, UUID userId) {
    EnvironmentRef environment = requireChange(environmentId, userId);
    AutoscalingPolicy policy =
        policies
            .findByEnvironmentId(environmentId)
            .orElseThrow(() -> new ConflictException("Autoscaling is not configured"));
    HpaOperations operations = hpa.getIfAvailable();
    Optional<Workload> workload = workload(environmentId);
    if (operations != null && workload.isPresent()) {
      try {
        operations.delete(workload.get().namespace(), hpaName(environmentId));
        operations.scale(workload.get().namespace(), workload.get().name(), 1);
      } catch (KubernetesClientException e) {
        throw new ConflictException("Kubernetes refused the change: " + e.getMessage());
      }
    }
    policy.disable(userId);
    events.save(
        new ScalingEvent(
            policy.getId(),
            environmentId,
            policy.getCurrentReplicas(),
            1,
            policy.getCurrentReplicas(),
            null,
            clock.instant(),
            "Autoscaling disabled; back to 1 replica",
            ScalingEventSource.POLICY));
    audit.record(
        environment.organizationId(),
        userId,
        AuditAction.AUTOSCALING_DISABLED,
        "environment",
        environmentId,
        Map.of("environment", environment.type().name()));
    return toResponse(environments.snapshot(environmentId));
  }

  /**
   * Creates or re-targets the environment's HPA. Never throws: problems become the policy's sync
   * status, shown to the user as an actionable message.
   */
  @Transactional
  public void apply(AutoscalingPolicy policy) {
    if (!policy.isEnabled()) {
      return;
    }
    HpaOperations operations = hpa.getIfAvailable();
    if (operations == null) {
      policy.error("Kubernetes is not enabled on this CloudFlow installation", clock.instant());
      return;
    }
    Optional<Workload> workload = workload(policy.getEnvironmentId());
    if (workload.isEmpty()) {
      policy.waiting(
          "Applies when the environment has a running deployment on Kubernetes", clock.instant());
      return;
    }
    try {
      if (!operations.deploymentExists(workload.get().namespace(), workload.get().name())) {
        policy.error(
            "The Kubernetes Deployment " + workload.get().name() + " was not found",
            clock.instant());
        return;
      }
      operations.apply(
          workload.get().namespace(),
          hpaName(policy.getEnvironmentId()),
          workload.get().name(),
          policy.getMinReplicas(),
          policy.getMaxReplicas(),
          policy.getCpuTargetPercent(),
          policy.getMemoryTargetPercent());
      policy.applied(workload.get().name(), clock.instant());
    } catch (KubernetesClientException e) {
      policy.error("Kubernetes refused the HPA: " + e.getMessage(), clock.instant());
    }
  }

  /** Reads the HPA and records replica changes. Called by the scheduler. */
  @Transactional
  public void sync(UUID policyId) {
    AutoscalingPolicy policy = policies.findById(policyId).orElse(null);
    HpaOperations operations = hpa.getIfAvailable();
    if (policy == null || !policy.isEnabled() || operations == null) {
      return;
    }
    Optional<Workload> workload = workload(policy.getEnvironmentId());
    if (workload.isEmpty()
        || policy.getSyncStatus() != SyncStatus.APPLIED
        || !workload.get().name().equals(policy.getWorkloadName())) {
      apply(policy); // new deployment, or waiting/error state that may have resolved
      if (policy.getSyncStatus() != SyncStatus.APPLIED) {
        return;
      }
    }
    Optional<HpaStatus> status;
    try {
      status = operations.status(workload.get().namespace(), hpaName(policy.getEnvironmentId()));
    } catch (KubernetesClientException e) {
      policy.error("Could not read the HPA: " + e.getMessage(), clock.instant());
      return;
    }
    if (status.isEmpty()) {
      apply(policy); // deleted outside CloudFlow
      return;
    }
    HpaStatus hpaStatus = status.get();
    Integer before = policy.getCurrentReplicas();
    Integer desiredBefore = policy.getDesiredReplicas();
    String problem = hpaStatus.problem();
    policy.observe(
        hpaStatus.currentReplicas(),
        hpaStatus.desiredReplicas(),
        hpaStatus.cpuPercent(),
        hpaStatus.lastScaleTime(),
        problem,
        clock.instant());
    boolean changed =
        hpaStatus.desiredReplicas() != null
            && (!hpaStatus.desiredReplicas().equals(desiredBefore)
                || (hpaStatus.currentReplicas() != null
                    && !hpaStatus.currentReplicas().equals(before)));
    if (changed && (before != null || desiredBefore != null)) {
      events.save(
          new ScalingEvent(
              policy.getId(),
              policy.getEnvironmentId(),
              before,
              hpaStatus.desiredReplicas(),
              hpaStatus.currentReplicas(),
              hpaStatus.cpuPercent(),
              clock.instant(),
              describe(before, hpaStatus),
              ScalingEventSource.HPA));
    }
  }

  @Transactional(readOnly = true)
  public List<UUID> enabledPolicyIds() {
    return policies.findAllByEnabledTrue().stream().map(AutoscalingPolicy::getId).toList();
  }

  @Transactional(readOnly = true)
  public Optional<UUID> policyIdFor(UUID environmentId) {
    return policies
        .findByEnvironmentId(environmentId)
        .filter(AutoscalingPolicy::isEnabled)
        .map(AutoscalingPolicy::getId);
  }

  private static String describe(Integer before, HpaStatus status) {
    String direction =
        before == null || status.desiredReplicas() == null
            ? "Replicas observed"
            : status.desiredReplicas() > before
                ? "Scaled up"
                : status.desiredReplicas() < before ? "Scaled down" : "Replicas settled";
    return direction
        + " to "
        + status.desiredReplicas()
        + (status.cpuPercent() == null ? "" : " at " + status.cpuPercent() + "% CPU")
        + " — "
        + status.summary();
  }

  /** Why the environment cannot autoscale, if it cannot. */
  public Optional<String> unavailableReason(UUID environmentId) {
    if (hpa.getIfAvailable() == null) {
      return Optional.of(
          "Kubernetes is not enabled on this CloudFlow installation; autoscaling needs it");
    }
    if (configs.settings(environmentId).target() != DeploymentTarget.KUBERNETES) {
      return Optional.of(
          "Autoscaling needs the Kubernetes deployment target; change the target in Configuration"
              + " and redeploy");
    }
    return Optional.empty();
  }

  private boolean metricsAvailable() {
    HpaOperations operations = hpa.getIfAvailable();
    try {
      return operations != null && operations.metricsAvailable();
    } catch (RuntimeException e) {
      return false;
    }
  }

  private AutoscalingResponse toResponse(EnvironmentSnapshot environment) {
    Optional<String> unavailable = unavailableReason(environment.id());
    Optional<AutoscalingPolicy> policy = policies.findByEnvironmentId(environment.id());
    Boolean metrics = unavailable.isPresent() ? null : metricsAvailable();
    return new AutoscalingResponse(
        environment.id(),
        environment.type(),
        configs.settings(environment.id()).target(),
        unavailable.isEmpty(),
        unavailable.orElse(null),
        policy.isPresent(),
        policy.map(AutoscalingPolicy::isEnabled).orElse(false),
        policy.map(AutoscalingPolicy::getMinReplicas).orElse(null),
        policy.map(AutoscalingPolicy::getMaxReplicas).orElse(null),
        policy.map(AutoscalingPolicy::getCpuTargetPercent).orElse(null),
        policy.map(AutoscalingPolicy::getMemoryTargetPercent).orElse(null),
        policy.map(AutoscalingPolicy::getSyncStatus).orElse(null),
        policy.map(AutoscalingPolicy::getLastError).orElse(null),
        policy.map(AutoscalingPolicy::getWorkloadName).orElse(null),
        policy.map(AutoscalingPolicy::getCurrentReplicas).orElse(null),
        policy.map(AutoscalingPolicy::getDesiredReplicas).orElse(null),
        policy.map(AutoscalingPolicy::getCurrentCpuPercent).orElse(null),
        policy.map(AutoscalingPolicy::getLastScaleTime).orElse(null),
        policy.map(AutoscalingPolicy::getLastSyncedAt).orElse(null),
        metrics);
  }

  private EnvironmentRef requireChange(UUID environmentId, UUID userId) {
    return environmentAccess.require(
        environmentId,
        userId,
        Permission.DEPLOYMENT_TRIGGER,
        Permission.DEPLOYMENT_TRIGGER_PRODUCTION);
  }

  /** The Kubernetes Deployment serving the environment, from the workload id k8s:ns/name. */
  private Optional<Workload> workload(UUID environmentId) {
    return deployments
        .activeFor(environmentId)
        .map(ActiveDeployment::containerId)
        .filter(id -> id != null && id.startsWith("k8s:"))
        .map(id -> id.substring(4).split("/", 2))
        .filter(parts -> parts.length == 2)
        .map(parts -> new Workload(parts[0], parts[1]));
  }

  record Workload(String namespace, String name) {}
}
