package com.cloudflow.canary.service;

import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.canary.config.CanaryProperties;
import com.cloudflow.canary.domain.CanaryPolicy;
import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.CanaryRolloutStage;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.canary.dto.CanaryRolloutResponse;
import com.cloudflow.canary.dto.CanaryStageResponse;
import com.cloudflow.canary.dto.StartCanaryRequest;
import com.cloudflow.canary.repository.CanaryRolloutRepository;
import com.cloudflow.canary.repository.CanaryRolloutStageRepository;
import com.cloudflow.common.exception.ConflictException;
import com.cloudflow.common.exception.InvalidRequestException;
import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.dto.ActiveDeployment;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.deployment.service.DeploymentService;
import com.cloudflow.edge.config.EdgeProperties;
import com.cloudflow.edge.service.EdgeNames;
import com.cloudflow.environment.dto.EnvironmentRef;
import com.cloudflow.environment.dto.EnvironmentSnapshot;
import com.cloudflow.environment.service.EnvironmentAccessService;
import com.cloudflow.environment.service.EnvironmentLookupService;
import com.cloudflow.organization.domain.Permission;
import com.cloudflow.project.service.ProjectAccessService;
import com.cloudflow.project.service.ProjectLookupService;
import com.cloudflow.user.dto.UserSummary;
import com.cloudflow.user.service.UserService;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Starting, inspecting and steering canary rollouts. Same permissions as deploying. */
@Service
public class CanaryService {

  private static final Pattern VARIABLE_KEY = Pattern.compile("^[A-Z_][A-Z0-9_]{0,99}$");

  private final CanaryRolloutRepository rollouts;
  private final CanaryRolloutStageRepository stages;
  private final CanaryStepper stepper;
  private final DeploymentService deploymentService;
  private final DeploymentQueryService deployments;
  private final EnvironmentAccessService environmentAccess;
  private final EnvironmentLookupService environments;
  private final ProjectAccessService projectAccess;
  private final ProjectLookupService projects;
  private final UserService users;
  private final CanaryProperties properties;
  private final EdgeProperties edge;
  private final AuditLogger audit;
  private final Clock clock;

  public CanaryService(
      CanaryRolloutRepository rollouts,
      CanaryRolloutStageRepository stages,
      CanaryStepper stepper,
      DeploymentService deploymentService,
      DeploymentQueryService deployments,
      EnvironmentAccessService environmentAccess,
      EnvironmentLookupService environments,
      ProjectAccessService projectAccess,
      ProjectLookupService projects,
      UserService users,
      CanaryProperties properties,
      EdgeProperties edge,
      AuditLogger audit,
      Clock clock) {
    this.rollouts = rollouts;
    this.stages = stages;
    this.stepper = stepper;
    this.deploymentService = deploymentService;
    this.deployments = deployments;
    this.environmentAccess = environmentAccess;
    this.environments = environments;
    this.projectAccess = projectAccess;
    this.projects = projects;
    this.users = users;
    this.properties = properties;
    this.edge = edge;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional
  public CanaryRolloutResponse start(UUID environmentId, UUID userId, StartCanaryRequest request) {
    EnvironmentRef environment = requireTrigger(environmentId, userId);
    if (!edge.enabled()) {
      throw new ConflictException(
          "Canary rollouts need the CloudFlow edge router, which is not enabled here");
    }
    ActiveDeployment stable =
        deployments
            .activeFor(environmentId)
            .orElseThrow(
                () ->
                    new ConflictException(
                        "Deploy the environment normally first: a canary needs a stable version"));
    if (rollouts
        .findFirstByEnvironmentIdAndStatusIn(environmentId, RolloutStatus.ACTIVE)
        .isPresent()) {
      throw new ConflictException("A canary rollout is already running in this environment");
    }
    List<Integer> weights = request.stages() == null ? properties.stages() : request.stages();
    validateStages(weights);
    Map<String, String> extra =
        request.extraVariables() == null ? Map.of() : Map.copyOf(request.extraVariables());
    extra.keySet().forEach(CanaryService::validateKey);
    CanaryPolicy policy =
        new CanaryPolicy(
            request.observationSeconds() != null
                ? request.observationSeconds()
                : properties.observation().toSeconds(),
            Objects.requireNonNullElse(request.minRequests(), properties.minRequests()),
            Objects.requireNonNullElse(
                request.maxErrorRatePercent(), properties.maxErrorRatePercent()),
            Objects.requireNonNullElse(request.maxP95LatencyMs(), properties.maxP95LatencyMs()),
            properties.latencyRatio(),
            Objects.requireNonNullElse(request.maxCpuPercent(), properties.maxCpuPercent()));
    Deployment canary =
        deploymentService.queueCanary(environment, userId, request.commitSha(), extra);
    CanaryRollout rollout =
        rollouts.save(
            new CanaryRollout(
                environment.organizationId(),
                environment.projectId(),
                environmentId,
                stable.deploymentId(),
                canary.getId(),
                weights,
                policy,
                Boolean.TRUE.equals(request.syntheticTraffic()),
                userId,
                clock.instant()));
    audit.record(
        environment.organizationId(),
        userId,
        AuditAction.CANARY_STARTED,
        "canary_rollout",
        rollout.getId(),
        Map.of(
            "environment", environment.type().name(),
            "stages", weights.toString(),
            "canaryDeploymentId", canary.getId().toString(),
            "extraVariables", String.join(",", extra.keySet())));
    return toResponse(rollout);
  }

  @Transactional(readOnly = true)
  public CanaryRolloutResponse get(UUID rolloutId, UUID userId) {
    CanaryRollout rollout = load(rolloutId);
    try {
      environmentAccess.require(
          rollout.getEnvironmentId(),
          userId,
          Permission.DEPLOYMENT_READ,
          Permission.DEPLOYMENT_READ);
    } catch (ResourceNotFoundException e) {
      throw new ResourceNotFoundException("Canary rollout", rolloutId);
    }
    return toResponse(rollout);
  }

  @Transactional(readOnly = true)
  public List<CanaryRolloutResponse> listForEnvironment(UUID environmentId, UUID userId) {
    environmentAccess.require(
        environmentId, userId, Permission.DEPLOYMENT_READ, Permission.DEPLOYMENT_READ);
    return toResponses(rollouts.findTop20ByEnvironmentIdOrderByCreatedAtDesc(environmentId));
  }

  @Transactional(readOnly = true)
  public List<CanaryRolloutResponse> listForProject(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_READ);
    return toResponses(rollouts.findTop50ByProjectIdOrderByCreatedAtDesc(projectId));
  }

  @Transactional
  public CanaryRolloutResponse pause(UUID rolloutId, UUID userId) {
    CanaryRollout rollout = loadForChange(rolloutId, userId);
    if (rollout.getStatus() != RolloutStatus.PROGRESSING) {
      throw new ConflictException("Only a progressing rollout can be paused");
    }
    CanaryRolloutStage stage = currentStage(rollout);
    stepper.pause(rollout, stage, userId, "Paused by a user");
    return toResponse(rollout);
  }

  @Transactional
  public CanaryRolloutResponse resume(UUID rolloutId, UUID userId) {
    CanaryRollout rollout = loadForChange(rolloutId, userId);
    if (rollout.getStatus() != RolloutStatus.PAUSED) {
      throw new ConflictException("Only a paused rollout can be resumed");
    }
    rollout.resume(userId);
    CanaryRolloutStage stage = currentStage(rollout);
    if (stage != null) {
      stage.restartObservation(clock.instant().plus(properties.routingSettle()));
    }
    audit.record(
        rollout.getOrganizationId(),
        userId,
        AuditAction.CANARY_RESUMED,
        "canary_rollout",
        rollout.getId(),
        Map.of("stage", String.valueOf(rollout.getCurrentStage())));
    return toResponse(rollout);
  }

  /** Sends all traffic back to the stable version and stops the canary. */
  @Transactional
  public CanaryRolloutResponse rollback(UUID rolloutId, UUID userId) {
    CanaryRollout rollout = loadForChange(rolloutId, userId);
    if (!rollout.getStatus().isActive()) {
      throw new ConflictException("The rollout has already finished");
    }
    stepper.abort(rollout, RolloutStatus.ROLLED_BACK, userId, "Rolled back by a user");
    return toResponse(rollout);
  }

  private CanaryRolloutStage currentStage(CanaryRollout rollout) {
    return stages
        .findByRolloutIdAndStageNumber(rollout.getId(), rollout.getCurrentStage())
        .orElse(null);
  }

  private CanaryRollout loadForChange(UUID rolloutId, UUID userId) {
    CanaryRollout rollout = load(rolloutId);
    try {
      requireTrigger(rollout.getEnvironmentId(), userId);
    } catch (ResourceNotFoundException e) {
      throw new ResourceNotFoundException("Canary rollout", rolloutId);
    }
    return rollout;
  }

  private EnvironmentRef requireTrigger(UUID environmentId, UUID userId) {
    return environmentAccess.require(
        environmentId,
        userId,
        Permission.DEPLOYMENT_TRIGGER,
        Permission.DEPLOYMENT_TRIGGER_PRODUCTION);
  }

  private CanaryRollout load(UUID rolloutId) {
    return rollouts
        .findById(rolloutId)
        .orElseThrow(() -> new ResourceNotFoundException("Canary rollout", rolloutId));
  }

  static void validateStages(List<Integer> weights) {
    int previous = 0;
    for (Integer weight : weights) {
      if (weight == null || weight <= previous || weight > 100) {
        throw new InvalidRequestException(
            "stages", "Stages must increase strictly, between 1 and 100");
      }
      previous = weight;
    }
    if (previous != 100) {
      throw new InvalidRequestException("stages", "The last stage must send 100% to the canary");
    }
  }

  private static void validateKey(String key) {
    if (!VARIABLE_KEY.matcher(key).matches() || key.startsWith("CLOUDFLOW_")) {
      throw new InvalidRequestException(
          "extraVariables",
          "Keys use upper-case letters, digits and underscores and may not start with CLOUDFLOW_");
    }
  }

  private List<CanaryRolloutResponse> toResponses(List<CanaryRollout> list) {
    List<CanaryRolloutResponse> responses = new ArrayList<>();
    for (CanaryRollout rollout : list) {
      responses.add(toResponse(rollout));
    }
    return responses;
  }

  private CanaryRolloutResponse toResponse(CanaryRollout rollout) {
    List<CanaryRolloutStage> stageList =
        rollout.getId() == null
            ? List.of()
            : stages.findAllByRolloutIdOrderByStageNumberAsc(rollout.getId());
    Set<UUID> userIds = new HashSet<>();
    Stream.concat(
            Stream.of(rollout.getStartedBy(), rollout.getDecidedBy()),
            stageList.stream().map(CanaryRolloutStage::getDecidedBy))
        .filter(Objects::nonNull)
        .forEach(userIds::add);
    Map<UUID, String> names =
        users.findSummaries(userIds).values().stream()
            .collect(Collectors.toMap(UserSummary::id, UserSummary::username));
    Deployment stable = deployments.find(rollout.getStableDeploymentId()).orElse(null);
    Deployment canary = deployments.find(rollout.getCanaryDeploymentId()).orElse(null);
    EnvironmentSnapshot environment = environments.snapshot(rollout.getEnvironmentId());
    String routeUrl =
        edge.url(
            EdgeNames.environmentHost(
                projects.snapshot(rollout.getProjectId()).slug(),
                environment.type(),
                edge.domain()));
    return new CanaryRolloutResponse(
        rollout.getId(),
        rollout.getProjectId(),
        rollout.getEnvironmentId(),
        environment.type(),
        rollout.getStableDeploymentId(),
        stable == null ? null : stable.getCommitSha(),
        rollout.getCanaryDeploymentId(),
        canary == null ? null : canary.getCommitSha(),
        canary == null ? null : canary.getStatus().name(),
        rollout.getStatus(),
        rollout.getCurrentStage(),
        rollout.getStageWeights(),
        rollout.getCanaryWeight(),
        rollout.getPolicy(),
        rollout.isSyntheticTraffic(),
        canary == null ? List.of() : List.copyOf(canary.getExtraVariables().keySet()),
        routeUrl,
        names.get(rollout.getStartedBy()),
        rollout.getDecidedBy() == null
            ? (rollout.getStatus() == RolloutStatus.FAILED ? "cloudflow" : null)
            : names.get(rollout.getDecidedBy()),
        rollout.getStartedAt(),
        rollout.getCompletedAt(),
        rollout.getFailureReason(),
        stageList.stream()
            .map(
                stage ->
                    CanaryStageResponse.from(
                        stage,
                        stage.getDecidedBy() == null ? null : names.get(stage.getDecidedBy())))
            .toList());
  }
}
