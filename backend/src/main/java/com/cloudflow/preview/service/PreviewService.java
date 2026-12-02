package com.cloudflow.preview.service;

import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.cicd.domain.GithubPullRequestEvent;
import com.cloudflow.common.exception.ConflictException;
import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.common.exception.UnprocessableException;
import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.environment.domain.EnvironmentType;
import com.cloudflow.environment.dto.EnvironmentSnapshot;
import com.cloudflow.environment.service.DeploymentConfigService;
import com.cloudflow.environment.service.EnvironmentLookupService;
import com.cloudflow.github.client.GithubModels.PullRequest;
import com.cloudflow.github.service.GithubService;
import com.cloudflow.organization.domain.Permission;
import com.cloudflow.preview.config.PreviewProperties;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.domain.PreviewTriggerSource;
import com.cloudflow.preview.dto.PreviewResponse;
import com.cloudflow.preview.repository.PreviewEnvironmentRepository;
import com.cloudflow.project.dto.ProjectRef;
import com.cloudflow.project.dto.ProjectSnapshot;
import com.cloudflow.project.service.ProjectAccessService;
import com.cloudflow.project.service.ProjectLookupService;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The preview environment manager: turns pull request events (webhooks, or a user's request) into
 * preview state and queues the builds and cleanups. Previews never use Production: they reuse the
 * build settings and non-secret variables of the Development (or else Staging) environment.
 */
@Service
public class PreviewService {

  private static final Logger log = LoggerFactory.getLogger(PreviewService.class);
  private static final Set<String> BUILD_ACTIONS =
      Set.of("opened", "reopened", "synchronize", "ready_for_review");

  private final PreviewEnvironmentRepository repository;
  private final ProjectAccessService projectAccess;
  private final ProjectLookupService projects;
  private final EnvironmentLookupService environments;
  private final DeploymentConfigService configs;
  private final GithubService github;
  private final PreviewProperties properties;
  private final ApplicationEventPublisher events;
  private final AuditLogger audit;
  private final Clock clock;

  public PreviewService(
      PreviewEnvironmentRepository repository,
      ProjectAccessService projectAccess,
      ProjectLookupService projects,
      EnvironmentLookupService environments,
      DeploymentConfigService configs,
      GithubService github,
      PreviewProperties properties,
      ApplicationEventPublisher events,
      AuditLogger audit,
      Clock clock) {
    this.repository = repository;
    this.projectAccess = projectAccess;
    this.projects = projects;
    this.environments = environments;
    this.configs = configs;
    this.github = github;
    this.properties = properties;
    this.events = events;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public List<PreviewResponse> list(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_READ);
    return repository.findAllByProjectIdOrderByPullRequestNumberDesc(projectId).stream()
        .map(PreviewResponse::from)
        .toList();
  }

  @Transactional(readOnly = true)
  public PreviewResponse get(UUID previewId, UUID userId) {
    PreviewEnvironment preview = load(previewId);
    authorize(preview, userId, Permission.DEPLOYMENT_READ);
    return PreviewResponse.from(preview);
  }

  /** Creates (or refreshes) the preview of an open pull request on a user's request. */
  @Transactional
  public PreviewResponse create(UUID projectId, UUID userId, int pullRequestNumber) {
    ProjectRef project =
        projectAccess.requirePermission(projectId, userId, Permission.DEPLOYMENT_TRIGGER);
    requireEnabled();
    ProjectSnapshot snapshot = projects.snapshot(projectId);
    PullRequest pullRequest =
        github
            .findOpenPullRequest(
                userId, snapshot.repositoryOwner(), snapshot.repositoryName(), pullRequestNumber)
            .orElseThrow(
                () ->
                    new UnprocessableException(
                        "Pull request #" + pullRequestNumber + " is not open",
                        List.of(
                            new UnprocessableException.FieldIssue(
                                "pullRequestNumber", "No open pull request with this number"))));
    PreviewEnvironment preview =
        upsert(
            project.id(),
            project.organizationId(),
            pullRequestNumber,
            pullRequest.title(),
            pullRequest.htmlUrl(),
            pullRequest.user() == null ? null : pullRequest.user().login(),
            pullRequest.head().ref(),
            pullRequest.head().sha(),
            userId,
            PreviewTriggerSource.MANUAL,
            true);
    return PreviewResponse.from(preview);
  }

  /** Builds the current commit again (e.g. after a failure). */
  @Transactional
  public PreviewResponse redeploy(UUID previewId, UUID userId) {
    PreviewEnvironment preview = load(previewId);
    authorize(preview, userId, Permission.DEPLOYMENT_TRIGGER);
    if (preview.getStatus() == PreviewStatus.CLEANING
        || preview.getStatus() == PreviewStatus.DELETED) {
      throw new ConflictException("The preview was removed; open it again from the pull request");
    }
    if (PreviewStatus.WORKING.contains(preview.getStatus())) {
      throw new ConflictException("The preview is already being built");
    }
    preview.requestCommit(
        preview.getBranchName(),
        preview.getCommitSha(),
        preview.getPullRequestTitle(),
        preview.getPullRequestUrl(),
        preview.getAuthorLogin(),
        preview.getBaseEnvironmentId(),
        preview.getTarget(),
        userId,
        clock.instant(),
        properties.ttl());
    audit.record(
        preview.getOrganizationId(),
        userId,
        AuditAction.PREVIEW_UPDATED,
        "preview",
        preview.getId(),
        Map.of(
            "pullRequest", String.valueOf(preview.getPullRequestNumber()), "reason", "redeploy"));
    events.publishEvent(new PreviewJobEvent(preview.getId(), PreviewJobEvent.Kind.BUILD));
    return PreviewResponse.from(preview);
  }

  /** Removes the preview and everything it owns. */
  @Transactional
  public PreviewResponse cleanup(UUID previewId, UUID userId) {
    PreviewEnvironment preview = load(previewId);
    authorize(preview, userId, Permission.DEPLOYMENT_TRIGGER);
    requestCleanup(preview);
    return PreviewResponse.from(preview);
  }

  /** Cleanup without a user (pull request closed, expiry). */
  @Transactional
  public void cleanupInternal(UUID previewId) {
    repository.findById(previewId).ifPresent(this::requestCleanup);
  }

  /** Reacts to verified pull request webhooks. Runs inside the webhook's transaction. */
  @EventListener
  public void onPullRequest(GithubPullRequestEvent event) {
    if (!properties.enabled() || event.headSha() == null || event.headBranch() == null) {
      return;
    }
    for (UUID projectId : event.projectIds()) {
      try {
        if (BUILD_ACTIONS.contains(event.action())) {
          UUID organizationId = projects.snapshot(projectId).organizationId();
          upsert(
              projectId,
              organizationId,
              event.number(),
              event.title(),
              event.htmlUrl(),
              event.authorLogin(),
              event.headBranch(),
              event.headSha(),
              null,
              PreviewTriggerSource.WEBHOOK,
              false);
        } else if ("closed".equals(event.action())) {
          repository
              .findByProjectIdAndPullRequestNumber(projectId, event.number())
              .ifPresent(this::requestCleanup);
        }
      } catch (RuntimeException e) {
        log.warn("Preview for PR #{} of project {} failed", event.number(), projectId, e);
      }
    }
  }

  private PreviewEnvironment upsert(
      UUID projectId,
      UUID organizationId,
      int number,
      String title,
      String url,
      String author,
      String branch,
      String sha,
      UUID userId,
      PreviewTriggerSource source,
      boolean userRequest) {
    Optional<PreviewEnvironment> existing =
        repository.findByProjectIdAndPullRequestNumber(projectId, number);
    boolean revived = existing.map(p -> p.getStatus() == PreviewStatus.DELETED).orElse(true);
    if (existing.isPresent()
        && !revived
        && sha.equals(existing.get().getCommitSha())
        && existing.get().getStatus() != PreviewStatus.FAILED
        && !userRequest) {
      // A repeated event for the commit that is already built or building: nothing to do.
      existing.get().touch(clock.instant(), properties.ttl());
      return existing.get();
    }
    if (existing.isPresent() && existing.get().getStatus() == PreviewStatus.CLEANING) {
      throw new ConflictException("The preview is being removed; try again in a moment");
    }
    if (revived
        && repository.countByProjectIdAndStatusNot(projectId, PreviewStatus.DELETED)
            >= properties.maxActivePerProject()) {
      if (userRequest) {
        throw new ConflictException(
            "This project already has "
                + properties.maxActivePerProject()
                + " previews; remove one first");
      }
      log.info("Preview limit reached for project {}; PR #{} skipped", projectId, number);
      return existing.orElse(null);
    }
    Optional<EnvironmentSnapshot> base = baseEnvironment(projectId);
    PreviewEnvironment preview =
        existing.orElseGet(() -> new PreviewEnvironment(organizationId, projectId, number, source));
    preview.requestCommit(
        branch,
        sha,
        title,
        url,
        author,
        base.map(EnvironmentSnapshot::id).orElse(null),
        base.map(env -> configs.settings(env.id()).target()).orElse(DeploymentTarget.DOCKER),
        userId,
        clock.instant(),
        properties.ttl());
    preview = repository.save(preview);
    Map<String, String> details =
        Map.of(
            "pullRequest",
            String.valueOf(number),
            "branch",
            branch,
            "commitSha",
            sha,
            "source",
            source.name());
    if (userId != null) {
      audit.record(
          organizationId,
          userId,
          revived ? AuditAction.PREVIEW_CREATED : AuditAction.PREVIEW_UPDATED,
          "preview",
          preview.getId(),
          details);
    } else {
      audit.recordWithUsername(
          organizationId,
          null,
          "github-webhook",
          revived ? AuditAction.PREVIEW_CREATED : AuditAction.PREVIEW_UPDATED,
          "preview",
          preview.getId(),
          details);
    }
    events.publishEvent(new PreviewJobEvent(preview.getId(), PreviewJobEvent.Kind.BUILD));
    return preview;
  }

  /** Development first, then Staging; never Production. */
  private Optional<EnvironmentSnapshot> baseEnvironment(UUID projectId) {
    return environments.forProject(projectId).stream()
        .filter(env -> env.type() != EnvironmentType.PRODUCTION)
        .min(Comparator.comparing(EnvironmentSnapshot::type));
  }

  private void requestCleanup(PreviewEnvironment preview) {
    if (preview.getStatus() == PreviewStatus.DELETED) {
      return;
    }
    preview.startCleanup();
    events.publishEvent(new PreviewJobEvent(preview.getId(), PreviewJobEvent.Kind.CLEANUP));
  }

  private void requireEnabled() {
    if (!properties.enabled()) {
      throw new ConflictException("Preview environments are disabled on this installation");
    }
  }

  private void authorize(PreviewEnvironment preview, UUID userId, Permission permission) {
    try {
      projectAccess.requirePermission(preview.getProjectId(), userId, permission);
    } catch (ResourceNotFoundException e) {
      throw new ResourceNotFoundException("Preview", preview.getId());
    }
  }

  private PreviewEnvironment load(UUID previewId) {
    return repository
        .findById(previewId)
        .orElseThrow(() -> new ResourceNotFoundException("Preview", previewId));
  }
}
