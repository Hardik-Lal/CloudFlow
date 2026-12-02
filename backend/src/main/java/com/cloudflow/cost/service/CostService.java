package com.cloudflow.cost.service;

import com.cloudflow.assistant.client.AiModels.CostExplainRequest;
import com.cloudflow.assistant.client.AiModels.CostExplanation;
import com.cloudflow.assistant.client.AiServiceClient;
import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.autoscaling.domain.AutoscalingPolicy;
import com.cloudflow.autoscaling.repository.AutoscalingPolicyRepository;
import com.cloudflow.common.exception.ConflictException;
import com.cloudflow.common.exception.ExternalServiceException;
import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.cost.config.CostProperties;
import com.cloudflow.cost.domain.CostCalculation;
import com.cloudflow.cost.domain.CostCalculation.Allocation;
import com.cloudflow.cost.domain.CostRecommendation;
import com.cloudflow.cost.domain.CostRecord;
import com.cloudflow.cost.domain.PricingRate;
import com.cloudflow.cost.domain.RecommendationStatus;
import com.cloudflow.cost.domain.RecommendationType;
import com.cloudflow.cost.domain.ResourceType;
import com.cloudflow.cost.dto.CostDtos.CostItem;
import com.cloudflow.cost.dto.CostDtos.EnvironmentTrend;
import com.cloudflow.cost.dto.CostDtos.OrganizationCostSummary;
import com.cloudflow.cost.dto.CostDtos.ProjectCostResponse;
import com.cloudflow.cost.dto.CostDtos.ProjectCostSummary;
import com.cloudflow.cost.dto.CostDtos.RateResponse;
import com.cloudflow.cost.dto.CostDtos.RecommendationResponse;
import com.cloudflow.cost.dto.CostDtos.ReviewRequest;
import com.cloudflow.cost.dto.CostDtos.TrendPoint;
import com.cloudflow.cost.repository.CostRecommendationRepository;
import com.cloudflow.cost.repository.CostRecordRepository;
import com.cloudflow.cost.repository.PricingRateRepository;
import com.cloudflow.cost.service.RecommendationRules.Finding;
import com.cloudflow.deployment.config.KubernetesProperties;
import com.cloudflow.deployment.dto.ActiveDeployment;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.environment.domain.DeploymentSettings;
import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.environment.dto.EnvironmentSnapshot;
import com.cloudflow.environment.service.DeploymentConfigService;
import com.cloudflow.environment.service.EnvironmentAccessService;
import com.cloudflow.environment.service.EnvironmentLookupService;
import com.cloudflow.organization.domain.Permission;
import com.cloudflow.organization.service.OrganizationAccessService;
import com.cloudflow.preview.config.PreviewProperties;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.repository.PreviewEnvironmentRepository;
import com.cloudflow.preview.service.PreviewService;
import com.cloudflow.project.dto.ProjectSnapshot;
import com.cloudflow.project.service.ProjectAccessService;
import com.cloudflow.project.service.ProjectLookupService;
import com.cloudflow.user.dto.UserSummary;
import com.cloudflow.user.service.UserService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cloud cost optimization: modeled monthly estimates from a versioned price catalog and the
 * reserved capacity of each environment and preview, plus evidence-based recommendations from
 * measured usage. Nothing here changes infrastructure without a person accepting it.
 */
@Service
public class CostService {

  public static final String ESTIMATE_NOTICE =
      "Estimated (modeled) costs from CloudFlow's price catalog and reserved capacity — not"
          + " provider-billed amounts.";

  private final CostRecordRepository records;
  private final CostRecommendationRepository recommendations;
  private final PricingRateRepository rates;
  private final DeploymentQueryService deployments;
  private final DeploymentConfigService configs;
  private final EnvironmentLookupService environments;
  private final EnvironmentAccessService environmentAccess;
  private final ProjectAccessService projectAccess;
  private final ProjectLookupService projects;
  private final OrganizationAccessService organizationAccess;
  private final PreviewEnvironmentRepository previews;
  private final PreviewService previewService;
  private final PreviewProperties previewProperties;
  private final AutoscalingPolicyRepository autoscalingPolicies;
  private final KubernetesProperties kubernetes;
  private final UsageReader usageReader;
  private final AiServiceClient ai;
  private final UserService users;
  private final CostProperties properties;
  private final AuditLogger audit;
  private final Clock clock;

  public CostService(
      CostRecordRepository records,
      CostRecommendationRepository recommendations,
      PricingRateRepository rates,
      DeploymentQueryService deployments,
      DeploymentConfigService configs,
      EnvironmentLookupService environments,
      EnvironmentAccessService environmentAccess,
      ProjectAccessService projectAccess,
      ProjectLookupService projects,
      OrganizationAccessService organizationAccess,
      PreviewEnvironmentRepository previews,
      PreviewService previewService,
      PreviewProperties previewProperties,
      AutoscalingPolicyRepository autoscalingPolicies,
      KubernetesProperties kubernetes,
      UsageReader usageReader,
      AiServiceClient ai,
      UserService users,
      CostProperties properties,
      AuditLogger audit,
      Clock clock) {
    this.records = records;
    this.recommendations = recommendations;
    this.rates = rates;
    this.deployments = deployments;
    this.configs = configs;
    this.environments = environments;
    this.environmentAccess = environmentAccess;
    this.projectAccess = projectAccess;
    this.projects = projects;
    this.organizationAccess = organizationAccess;
    this.previews = previews;
    this.previewService = previewService;
    this.previewProperties = previewProperties;
    this.autoscalingPolicies = autoscalingPolicies;
    this.kubernetes = kubernetes;
    this.usageReader = usageReader;
    this.ai = ai;
    this.users = users;
    this.properties = properties;
    this.audit = audit;
    this.clock = clock;
  }

  // ---- reading ----

  @Transactional
  public ProjectCostResponse project(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_READ);
    Optional<CostRecord> latest = records.findFirstByProjectIdOrderByCreatedAtDesc(projectId);
    if (latest.isEmpty()) {
      recalculate(projectId);
      latest = records.findFirstByProjectIdOrderByCreatedAtDesc(projectId);
    }
    return toResponse(projectId, latest);
  }

  @Transactional
  public ProjectCostResponse recalculate(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_READ);
    recalculate(projectId);
    return toResponse(projectId, records.findFirstByProjectIdOrderByCreatedAtDesc(projectId));
  }

  @Transactional(readOnly = true)
  public OrganizationCostSummary organization(UUID organizationId, UUID userId) {
    organizationAccess.requirePermission(organizationId, userId, Permission.DEPLOYMENT_READ);
    List<ProjectCostSummary> summaries = new ArrayList<>();
    for (UUID projectId : projects.idsInOrganization(organizationId)) {
      ProjectSnapshot project = projects.snapshot(projectId);
      Optional<CostRecord> latest = records.findFirstByProjectIdOrderByCreatedAtDesc(projectId);
      BigDecimal total =
          latest
              .map(
                  record ->
                      records.findAllByCalculationId(record.getCalculationId()).stream()
                          .map(CostRecord::getEstimatedCost)
                          .reduce(BigDecimal.ZERO, BigDecimal::add))
              .orElse(BigDecimal.ZERO);
      List<CostRecommendation> open =
          recommendations.findAllByProjectIdOrderByCreatedAtDesc(projectId).stream()
              .filter(r -> r.getStatus() == RecommendationStatus.OPEN)
              .toList();
      summaries.add(
          new ProjectCostSummary(
              projectId,
              project.name(),
              money(total),
              latest.map(CostRecord::getCreatedAt).orElse(null),
              open.size(),
              money(
                  open.stream()
                      .map(CostRecommendation::getEstimatedSavingsHigh)
                      .reduce(BigDecimal.ZERO, BigDecimal::add))));
    }
    return new OrganizationCostSummary(
        organizationId,
        "USD",
        money(
            summaries.stream()
                .map(ProjectCostSummary::totalMonthly)
                .reduce(BigDecimal.ZERO, BigDecimal::add)),
        money(
            summaries.stream()
                .map(ProjectCostSummary::potentialSavingsHigh)
                .reduce(BigDecimal.ZERO, BigDecimal::add)),
        ESTIMATE_NOTICE,
        summaries);
  }

  @Transactional(readOnly = true)
  public List<RecommendationResponse> recommendations(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_READ);
    return toResponses(recommendations.findAllByProjectIdOrderByCreatedAtDesc(projectId));
  }

  // ---- reviewing ----

  /**
   * A person's decision. Accepting a preview cleanup removes the preview (the acceptance is the
   * approval); accepting a right-sizing records the decision, and the change itself is made in the
   * environment's configuration, through the normal deployment controls.
   */
  @Transactional
  public RecommendationResponse review(UUID recommendationId, UUID userId, ReviewRequest request) {
    CostRecommendation recommendation = load(recommendationId);
    authorizeReview(recommendation, userId);
    if (recommendation.getStatus() != RecommendationStatus.OPEN) {
      throw new ConflictException("This recommendation was already reviewed");
    }
    boolean accept = request.decision() == ReviewRequest.Decision.ACCEPT;
    if (accept
        && recommendation.getRecommendationType() == RecommendationType.PREVIEW_CLEANUP
        && recommendation.getPreviewId() != null) {
      previewService.cleanup(recommendation.getPreviewId(), userId);
    }
    recommendation.review(
        accept ? RecommendationStatus.ACCEPTED : RecommendationStatus.DISMISSED,
        userId,
        request.note(),
        clock.instant());
    audit.record(
        recommendation.getOrganizationId(),
        userId,
        accept
            ? AuditAction.COST_RECOMMENDATION_ACCEPTED
            : AuditAction.COST_RECOMMENDATION_DISMISSED,
        "cost_recommendation",
        recommendation.getId(),
        Map.of(
            "type", recommendation.getRecommendationType().name(),
            "savingsHigh", recommendation.getEstimatedSavingsHigh().toPlainString()));
    return toResponses(List.of(recommendation)).getFirst();
  }

  /** Explains the recommendation from its stored evidence (AI when configured, else rules). */
  @Transactional
  public RecommendationResponse explain(UUID recommendationId, UUID userId) {
    CostRecommendation recommendation = load(recommendationId);
    try {
      projectAccess.requirePermission(recommendation.getProjectId(), userId, Permission.AI_USE);
    } catch (ResourceNotFoundException e) {
      throw new ResourceNotFoundException("Cost recommendation", recommendationId);
    }
    CostExplanation explanation;
    try {
      explanation =
          ai.explainCost(
              new CostExplainRequest(
                  recommendation.getRecommendationType().name(),
                  recommendation.getTitle(),
                  recommendation.getEvidenceJson(),
                  recommendation.getEstimatedSavingsLow().doubleValue(),
                  recommendation.getEstimatedSavingsHigh().doubleValue(),
                  recommendation.getCurrency()));
    } catch (ExternalServiceException e) {
      explanation = new CostExplanation(rulesExplanation(recommendation), "RULES");
    }
    recommendation.explain(explanation.explanation(), explanation.mode());
    return toResponses(List.of(recommendation)).getFirst();
  }

  // ---- calculating ----

  @Transactional(readOnly = true)
  public List<UUID> projectsToCalculate() {
    Set<UUID> ids = new HashSet<>();
    deployments.allActive().forEach(active -> ids.add(active.projectId()));
    previews.findAllByStatusNot(PreviewStatus.DELETED).forEach(p -> ids.add(p.getProjectId()));
    return List.copyOf(ids);
  }

  /** Recalculates the project's estimate and recommendations (internal; no user check). */
  @Transactional
  public void recalculate(UUID projectId) {
    Map<ResourceType, PricingRate> rateCard = rateCard();
    ProjectSnapshot project = projects.snapshot(projectId);
    UUID calculationId = UUID.randomUUID();
    Instant end = clock.instant();
    Instant start = end.minus(properties.usageWindow());
    PricingRate cpuRate = rateCard.get(ResourceType.CPU);
    PricingRate memoryRate = rateCard.get(ResourceType.MEMORY);
    Map<Finding, UUID[]> targets = new LinkedHashMap<>();

    for (EnvironmentSnapshot environment : environments.forProject(projectId)) {
      Optional<ActiveDeployment> active = deployments.activeFor(environment.id());
      if (active.isEmpty()) {
        continue;
      }
      DeploymentSettings settings = configs.settings(environment.id());
      List<String> assumptions = new ArrayList<>();
      BigDecimal vcpu = settings.cpuLimit();
      if (vcpu == null) {
        vcpu = properties.defaultCpu();
        assumptions.add("No CPU limit set: assumed " + vcpu.toPlainString() + " vCPU");
      }
      int memoryMb =
          settings.memoryLimitMb() == null
              ? properties.defaultMemoryMb()
              : settings.memoryLimitMb();
      if (settings.memoryLimitMb() == null) {
        assumptions.add("No memory limit set: assumed " + memoryMb + " MB");
      }
      Optional<AutoscalingPolicy> policy =
          autoscalingPolicies
              .findByEnvironmentId(environment.id())
              .filter(AutoscalingPolicy::isEnabled);
      int replicas =
          policy
              .map(
                  p -> p.getCurrentReplicas() != null ? p.getCurrentReplicas() : p.getMinReplicas())
              .orElse(1);
      if (policy.isPresent()) {
        assumptions.add("Autoscaled: priced at the current " + replicas + " replica(s)");
      }
      BigDecimal storageGb = storageGb(settings.target(), assumptions);
      String label = environmentLabel(environment);
      Usage usage = usageReader.read(environment.id());
      Map<String, Object> details = new LinkedHashMap<>();
      details.put("kind", "ENVIRONMENT");
      details.put("label", label);
      details.put("replicas", replicas);
      details.put("vcpu", vcpu);
      details.put("memoryMb", memoryMb);
      details.put("storageGb", storageGb);
      details.put("target", settings.target().name());
      details.put("assumptions", assumptions);
      details.put("usage", usage.toMap());
      save(
          project,
          environment.id(),
          null,
          calculationId,
          start,
          end,
          new Allocation(vcpu, CostCalculation.mbToGb(memoryMb), storageGb, replicas),
          rateCard,
          details);

      RecommendationRules.cpu(
              label,
              vcpu,
              replicas,
              usage,
              properties.minObservationHours(),
              properties.cpuLowPercent(),
              cpuRate,
              properties.hoursPerMonth())
          .ifPresent(f -> targets.put(f, new UUID[] {environment.id(), null}));
      RecommendationRules.memory(
              label,
              memoryMb,
              replicas,
              usage,
              properties.minObservationHours(),
              properties.memoryLowPercent(),
              memoryRate,
              properties.hoursPerMonth())
          .ifPresent(f -> targets.put(f, new UUID[] {environment.id(), null}));
      BigDecimal allocatedVcpu = vcpu;
      policy
          .flatMap(p -> replicaFinding(label, p, allocatedVcpu, memoryMb, cpuRate, memoryRate))
          .ifPresent(f -> targets.put(f, new UUID[] {environment.id(), null}));
    }

    for (PreviewEnvironment preview :
        previews.findAllByProjectIdOrderByPullRequestNumberDesc(projectId)) {
      if (preview.getStatus() == PreviewStatus.DELETED || preview.getWorkloadId() == null) {
        continue;
      }
      BigDecimal vcpu = previewProperties.cpuLimit();
      int memoryMb = previewProperties.memoryLimitMb();
      List<String> assumptions =
          List.of(
              "Preview priced at its caps: " + vcpu.toPlainString() + " vCPU, " + memoryMb + " MB");
      Map<String, Object> details = new LinkedHashMap<>();
      details.put("kind", "PREVIEW");
      details.put("label", "Preview PR #" + preview.getPullRequestNumber());
      details.put("replicas", 1);
      details.put("vcpu", vcpu);
      details.put("memoryMb", memoryMb);
      details.put("storageGb", BigDecimal.ZERO);
      details.put("target", preview.getTarget().name());
      details.put("assumptions", assumptions);
      details.put("usage", Map.of());
      BigDecimal monthly =
          save(
              project,
              null,
              preview.getId(),
              calculationId,
              start,
              end,
              new Allocation(vcpu, CostCalculation.mbToGb(memoryMb), BigDecimal.ZERO, 1),
              rateCard,
              details);
      Duration idle = Duration.between(preview.getLastActivityAt(), end);
      boolean expired = preview.isExpired(end);
      if (expired || idle.compareTo(properties.previewIdle()) >= 0) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("pullRequest", preview.getPullRequestNumber());
        evidence.put("status", preview.getStatus().name());
        evidence.put("lastActivityAt", preview.getLastActivityAt().toString());
        evidence.put("idleHours", Usage.round(idle.toMinutes() / 60.0));
        evidence.put("idleThresholdHours", properties.previewIdle().toHours());
        evidence.put("expiresAt", preview.getExpiresAt().toString());
        evidence.put("monthlyEstimate", monthly);
        evidence.put(
            "guardrail", "Confirm the pull request is finished before removing its preview");
        targets.put(
            new Finding(
                RecommendationType.PREVIEW_CLEANUP,
                "Remove the idle preview of PR #" + preview.getPullRequestNumber(),
                String.format(
                    Locale.ROOT,
                    "The preview has had no new commits or redeploys for %.1f h%s. It reserves %s"
                        + " vCPU and %d MB until it is removed.",
                    idle.toMinutes() / 60.0,
                    expired ? " and is past its expiry" : "",
                    vcpu.toPlainString(),
                    memoryMb),
                evidence,
                monthly,
                monthly),
            new UUID[] {null, preview.getId()});
      }
    }

    reconcile(project, targets, cpuRate.getCurrency());
  }

  private Optional<Finding> replicaFinding(
      String label,
      AutoscalingPolicy policy,
      BigDecimal vcpu,
      int memoryMb,
      PricingRate cpuRate,
      PricingRate memoryRate) {
    if (policy.getMinReplicas() <= 1
        || policy.getCurrentCpuPercent() == null
        || policy.getCurrentReplicas() == null
        || policy.getCurrentReplicas() > policy.getMinReplicas()
        || policy.getCurrentCpuPercent() * 2 >= policy.getCpuTargetPercent()) {
      return Optional.empty();
    }
    BigDecimal oneReplica =
        CostCalculation.cpuMonthly(vcpu, 1, cpuRate, properties.hoursPerMonth())
            .add(
                CostCalculation.memoryMonthly(
                    CostCalculation.mbToGb(memoryMb), 1, memoryRate, properties.hoursPerMonth()));
    Map<String, Object> evidence = new LinkedHashMap<>();
    evidence.put("minReplicas", policy.getMinReplicas());
    evidence.put("maxReplicas", policy.getMaxReplicas());
    evidence.put("currentReplicas", policy.getCurrentReplicas());
    evidence.put("cpuPercentOfRequest", policy.getCurrentCpuPercent());
    evidence.put("cpuTargetPercent", policy.getCpuTargetPercent());
    evidence.put("observedAt", String.valueOf(policy.getLastSyncedAt()));
    evidence.put("guardrail", "Keep enough replicas for availability during deployments");
    return Optional.of(
        new Finding(
            RecommendationType.REPLICA_REVIEW,
            "Review the minimum replicas of " + label,
            String.format(
                Locale.ROOT,
                "The autoscaler holds the minimum of %d replicas while CPU is %d%% of the request,"
                    + " less than half the %d%% target. One replica fewer would still scale up"
                    + " under load.",
                policy.getMinReplicas(),
                policy.getCurrentCpuPercent(),
                policy.getCpuTargetPercent()),
            evidence,
            money(oneReplica.divide(BigDecimal.TWO, RoundingMode.HALF_UP)),
            money(oneReplica)));
  }

  /** Creates or refreshes findings; open ones whose condition is gone are resolved. */
  private void reconcile(ProjectSnapshot project, Map<Finding, UUID[]> targets, String currency) {
    List<CostRecommendation> existing =
        recommendations.findAllByProjectIdOrderByCreatedAtDesc(project.id());
    Set<UUID> touched = new HashSet<>();
    for (Map.Entry<Finding, UUID[]> entry : targets.entrySet()) {
      Finding finding = entry.getKey();
      UUID environmentId = entry.getValue()[0];
      UUID previewId = entry.getValue()[1];
      Optional<CostRecommendation> match =
          existing.stream()
              .filter(r -> r.getRecommendationType() == finding.type())
              .filter(r -> Objects.equals(r.getEnvironmentId(), environmentId))
              .filter(r -> Objects.equals(r.getPreviewId(), previewId))
              .filter(
                  r ->
                      r.getStatus() == RecommendationStatus.OPEN
                          || r.getStatus() == RecommendationStatus.ACCEPTED
                          || (r.getStatus() == RecommendationStatus.DISMISSED
                              && r.getReviewedAt() != null
                              && r.getReviewedAt()
                                  .isAfter(clock.instant().minus(Duration.ofDays(7)))))
              .findFirst();
      if (match.isPresent() && match.get().getStatus() == RecommendationStatus.DISMISSED) {
        touched.add(match.get().getId());
        continue; // a person said no recently: do not nag
      }
      CostRecommendation recommendation =
          match.orElseGet(
              () ->
                  new CostRecommendation(
                      project.organizationId(),
                      project.id(),
                      environmentId,
                      previewId,
                      finding.type()));
      recommendation.refresh(
          finding.title(),
          finding.summary(),
          finding.evidence(),
          money(finding.savingsLow()),
          money(finding.savingsHigh()),
          currency);
      recommendations.save(recommendation);
      if (recommendation.getId() != null) {
        touched.add(recommendation.getId());
      }
    }
    for (CostRecommendation recommendation : existing) {
      if (!touched.contains(recommendation.getId())
          && (recommendation.getStatus() == RecommendationStatus.OPEN
              || recommendation.getStatus() == RecommendationStatus.ACCEPTED)) {
        recommendation.conditionCleared();
      }
    }
  }

  private BigDecimal save(
      ProjectSnapshot project,
      UUID environmentId,
      UUID previewId,
      UUID calculationId,
      Instant start,
      Instant end,
      Allocation allocation,
      Map<ResourceType, PricingRate> rateCard,
      Map<String, Object> details) {
    BigDecimal total = BigDecimal.ZERO;
    for (CostCalculation.Line line :
        CostCalculation.monthly(
            allocation,
            rateCard.get(ResourceType.CPU),
            rateCard.get(ResourceType.MEMORY),
            rateCard.get(ResourceType.STORAGE),
            properties.hoursPerMonth())) {
      Map<String, Object> assumptions = new LinkedHashMap<>(details);
      assumptions.put("rate", line.rate());
      assumptions.put("hoursPerMonth", properties.hoursPerMonth());
      assumptions.put(
          "formula",
          line.resourceType() == ResourceType.STORAGE
              ? "GB × rate per GB-month"
              : "quantity × rate per hour × " + properties.hoursPerMonth() + " h");
      records.save(
          new CostRecord(
              project.organizationId(),
              project.id(),
              environmentId,
              previewId,
              calculationId,
              start,
              end,
              line,
              rateCard.get(line.resourceType()).getId(),
              assumptions));
      total = total.add(line.monthlyCost());
    }
    return money(total);
  }

  private BigDecimal storageGb(DeploymentTarget target, List<String> assumptions) {
    if (target == DeploymentTarget.KUBERNETES) {
      String size = kubernetes.volumeSize().trim();
      BigDecimal gb = parseGi(size);
      assumptions.add("Data volume " + size + " priced as " + gb.toPlainString() + " GB");
      return gb;
    }
    assumptions.add("Docker data volume assumed " + properties.dockerVolumeGb() + " GB");
    return BigDecimal.valueOf(properties.dockerVolumeGb());
  }

  static BigDecimal parseGi(String size) {
    try {
      if (size.endsWith("Gi")) {
        return new BigDecimal(size.substring(0, size.length() - 2));
      }
      if (size.endsWith("Mi")) {
        return new BigDecimal(size.substring(0, size.length() - 2))
            .divide(BigDecimal.valueOf(1024), 4, RoundingMode.HALF_UP);
      }
      return new BigDecimal(size);
    } catch (NumberFormatException e) {
      return BigDecimal.ONE;
    }
  }

  private Map<ResourceType, PricingRate> rateCard() {
    LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    Map<ResourceType, PricingRate> card = new EnumMap<>(ResourceType.class);
    for (ResourceType type : ResourceType.values()) {
      card.put(
          type,
          rates.findEffective(properties.provider(), properties.region(), type, today).stream()
              .findFirst()
              .orElseThrow(
                  () ->
                      new ConflictException(
                          "The price catalog has no "
                              + type
                              + " rate for "
                              + properties.provider()
                              + " "
                              + properties.region())));
    }
    return card;
  }

  // ---- mapping ----

  private ProjectCostResponse toResponse(UUID projectId, Optional<CostRecord> latest) {
    List<CostRecord> lines =
        latest.map(r -> records.findAllByCalculationId(r.getCalculationId())).orElse(List.of());
    Map<String, List<CostRecord>> byWorkload =
        lines.stream()
            .collect(
                Collectors.groupingBy(
                    r ->
                        r.getEnvironmentId() != null
                            ? "e" + r.getEnvironmentId()
                            : "p" + r.getPreviewId(),
                    LinkedHashMap::new,
                    Collectors.toList()));
    List<CostItem> items = new ArrayList<>();
    List<EnvironmentTrend> trends = new ArrayList<>();
    for (List<CostRecord> group : byWorkload.values()) {
      CostRecord first = group.getFirst();
      Map<String, Object> details = first.getAssumptionsJson();
      BigDecimal cpu = cost(group, ResourceType.CPU);
      BigDecimal memory = cost(group, ResourceType.MEMORY);
      BigDecimal storage = cost(group, ResourceType.STORAGE);
      @SuppressWarnings("unchecked")
      List<String> assumptions = (List<String>) details.getOrDefault("assumptions", List.of());
      @SuppressWarnings("unchecked")
      Map<String, Object> usage = (Map<String, Object>) details.getOrDefault("usage", Map.of());
      BigDecimal vcpu = new BigDecimal(String.valueOf(details.get("vcpu")));
      int memoryMb = ((Number) details.get("memoryMb")).intValue();
      String label = String.valueOf(details.get("label"));
      items.add(
          new CostItem(
              String.valueOf(details.get("kind")),
              first.getEnvironmentId(),
              first.getPreviewId(),
              label,
              ((Number) details.get("replicas")).intValue(),
              vcpu,
              memoryMb,
              new BigDecimal(String.valueOf(details.get("storageGb"))),
              money(cpu),
              money(memory),
              money(storage),
              money(cpu.add(memory).add(storage)),
              usage,
              assumptions));
      if (first.getEnvironmentId() != null) {
        UsageReader.Trend trend = usageReader.trend(first.getEnvironmentId());
        trends.add(
            new EnvironmentTrend(
                first.getEnvironmentId(),
                label,
                vcpu,
                memoryMb,
                trend.cpuPercent().stream().map(p -> new TrendPoint(p.time(), p.value())).toList(),
                trend.memoryMb().stream().map(p -> new TrendPoint(p.time(), p.value())).toList()));
      }
    }
    Map<ResourceType, PricingRate> card;
    try {
      card = rateCard();
    } catch (ConflictException e) {
      card = Map.of();
    }
    List<String> assumptions =
        List.of(
            "Month = " + properties.hoursPerMonth() + " billable hours",
            "Compute is priced at reserved capacity (limits × replicas), not measured usage",
            "Prices: " + properties.provider() + " " + properties.region() + " catalog rates below",
            "Usage window for recommendations: last "
                + properties.usageWindow().toDays()
                + " day(s); at least "
                + properties.minObservationHours()
                + " h of samples required",
            "Network transfer and managed services are not included");
    return new ProjectCostResponse(
        projectId,
        "USD",
        latest.map(CostRecord::getCreatedAt).orElse(null),
        latest.map(CostRecord::getPeriodStart).orElse(null),
        latest.map(CostRecord::getPeriodEnd).orElse(null),
        properties.hoursPerMonth(),
        money(items.stream().map(CostItem::total).reduce(BigDecimal.ZERO, BigDecimal::add)),
        ESTIMATE_NOTICE,
        items,
        card.values().stream().map(RateResponse::from).toList(),
        assumptions,
        toResponses(recommendations.findAllByProjectIdOrderByCreatedAtDesc(projectId)),
        trends);
  }

  private List<RecommendationResponse> toResponses(List<CostRecommendation> list) {
    Set<UUID> reviewers =
        list.stream()
            .map(CostRecommendation::getReviewedBy)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    Map<UUID, String> names =
        users.findSummaries(reviewers).values().stream()
            .collect(Collectors.toMap(UserSummary::id, UserSummary::username));
    return list.stream()
        .map(r -> RecommendationResponse.from(r, names.get(r.getReviewedBy())))
        .toList();
  }

  private static BigDecimal cost(List<CostRecord> group, ResourceType type) {
    return group.stream()
        .filter(r -> r.getResourceType() == type)
        .map(CostRecord::getEstimatedCost)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private void authorizeReview(CostRecommendation recommendation, UUID userId) {
    try {
      if (recommendation.getEnvironmentId() != null) {
        environmentAccess.require(
            recommendation.getEnvironmentId(),
            userId,
            Permission.ENV_WRITE,
            Permission.ENV_WRITE_PRODUCTION);
      } else {
        projectAccess.requirePermission(
            recommendation.getProjectId(), userId, Permission.DEPLOYMENT_TRIGGER);
      }
    } catch (ResourceNotFoundException e) {
      throw new ResourceNotFoundException("Cost recommendation", recommendation.getId());
    }
  }

  private CostRecommendation load(UUID recommendationId) {
    return recommendations
        .findById(recommendationId)
        .orElseThrow(() -> new ResourceNotFoundException("Cost recommendation", recommendationId));
  }

  private String environmentLabel(EnvironmentSnapshot environment) {
    String type = environment.type().name().toLowerCase(Locale.ROOT);
    return Character.toUpperCase(type.charAt(0)) + type.substring(1);
  }

  /** Deterministic explanation that only restates the stored evidence. */
  static String rulesExplanation(CostRecommendation recommendation) {
    return recommendation.getSummary()
        + String.format(
            Locale.ROOT,
            " Estimated saving: %s–%s %s per month (a modeled range, not a quote). The range is"
                + " wide on purpose: the low end keeps more headroom. Review the evidence before"
                + " changing anything; CloudFlow does not apply it automatically.",
            recommendation
                .getEstimatedSavingsLow()
                .setScale(2, RoundingMode.HALF_UP)
                .toPlainString(),
            recommendation
                .getEstimatedSavingsHigh()
                .setScale(2, RoundingMode.HALF_UP)
                .toPlainString(),
            recommendation.getCurrency());
  }

  private static BigDecimal money(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }
}
