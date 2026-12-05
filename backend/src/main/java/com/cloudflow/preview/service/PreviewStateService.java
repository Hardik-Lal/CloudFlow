package com.cloudflow.preview.service;

import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.repository.PreviewEnvironmentRepository;
import com.cloudflow.project.service.ProjectLookupService;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Short transactions for each step of a preview build, so a long build never holds a database
 * connection. Every step checks that the preview still wants the commit being built: a newer commit
 * or a cleanup request supersedes the build.
 */
@Service
public class PreviewStateService {

  static final String SYSTEM_ACTOR = "cloudflow-previews";

  private final PreviewEnvironmentRepository repository;
  private final ProjectLookupService projects;
  private final AuditLogger audit;
  private final Clock clock;

  public PreviewStateService(
      PreviewEnvironmentRepository repository,
      ProjectLookupService projects,
      AuditLogger audit,
      Clock clock) {
    this.repository = repository;
    this.projects = projects;
    this.audit = audit;
    this.clock = clock;
  }

  /** Starts a queued build; empty if there is nothing to build. */
  @Transactional
  public Optional<PreviewJob> begin(UUID previewId) {
    Optional<PreviewEnvironment> found = repository.findById(previewId);
    if (found.isEmpty() || found.get().getStatus() != PreviewStatus.QUEUED) {
      return Optional.empty();
    }
    PreviewEnvironment preview = found.get();
    preview.advance(PreviewStatus.BUILDING, null);
    UUID actingUser =
        preview.getTriggeredBy() != null
            ? preview.getTriggeredBy()
            : projects.creatorId(preview.getProjectId());
    return Optional.of(
        new PreviewJob(
            preview.getId(),
            preview.getOrganizationId(),
            preview.getProjectId(),
            preview.getBaseEnvironmentId(),
            preview.getPullRequestNumber(),
            preview.getCommitSha(),
            preview.getTarget(),
            actingUser));
  }

  /** Whether the build of {@code sha} should go on (no newer commit, no cleanup). */
  @Transactional(readOnly = true)
  public boolean stillWanted(UUID previewId, String sha) {
    return repository
        .findById(previewId)
        .map(
            preview ->
                sha.equals(preview.getCommitSha())
                    && PreviewStatus.WORKING.contains(preview.getStatus()))
        .orElse(false);
  }

  @Transactional
  public void deploying(UUID previewId, String sha, String logTail) {
    PreviewEnvironment preview = load(previewId);
    if (sha.equals(preview.getCommitSha()) && preview.getStatus() == PreviewStatus.BUILDING) {
      preview.advance(PreviewStatus.DEPLOYING, logTail);
    }
  }

  /**
   * Records the healthy workload. If a newer commit arrived meanwhile the preview stays queued (it
   * serves this commit until the newer one is ready).
   *
   * @return the workload this one replaced, to be removed; or this workload itself if the preview
   *     is being cleaned up and the new workload must not survive
   */
  @Transactional
  public Optional<String> ready(UUID previewId, ReadyWorkload workload, String logTail) {
    PreviewEnvironment preview = load(previewId);
    if (preview.getStatus() == PreviewStatus.CLEANING
        || preview.getStatus() == PreviewStatus.DELETED) {
      return Optional.of(workload.workloadId());
    }
    boolean current = workload.sha().equals(preview.getCommitSha());
    String previous =
        preview.ready(
            workload.sha(),
            workload.imageTag(),
            workload.workloadId(),
            workload.workloadName(),
            workload.hostPort(),
            workload.containerPort(),
            workload.namespace(),
            workload.previewUrl(),
            workload.directUrl(),
            logTail,
            clock.instant());
    if (!current) {
      // A newer commit is queued; this one serves until that build is ready.
      preview.advance(PreviewStatus.QUEUED, null);
    }
    record(
        preview,
        AuditAction.PREVIEW_READY,
        Map.of("commitSha", workload.sha(), "url", String.valueOf(workload.previewUrl())));
    return Optional.ofNullable(previous);
  }

  /**
   * Marks the build failed, unless a newer commit superseded it (then the preview stays queued).
   *
   * @param sha the commit that failed, or {@code null} when the build could not start at all
   */
  @Transactional
  public void fail(UUID previewId, String sha, String reason, String logTail) {
    repository
        .findById(previewId)
        .ifPresent(
            preview -> {
              if (!PreviewStatus.WORKING.contains(preview.getStatus())
                  || (sha != null
                      && !sha.equals(preview.getCommitSha())
                      && preview.getStatus() == PreviewStatus.QUEUED)) {
                return;
              }
              preview.fail(reason, logTail);
              record(preview, AuditAction.PREVIEW_FAILED, Map.of("reason", truncate(reason)));
            });
  }

  @Transactional(readOnly = true)
  public PreviewEnvironment get(UUID previewId) {
    return load(previewId);
  }

  @Transactional(readOnly = true)
  public boolean hasQueuedBuild(UUID previewId) {
    return repository
        .findById(previewId)
        .map(preview -> preview.getStatus() == PreviewStatus.QUEUED)
        .orElse(false);
  }

  @Transactional
  public void cleanupFailed(UUID previewId, String reason) {
    load(previewId).cleanupFailed(reason);
  }

  @Transactional
  public void deleted(UUID previewId) {
    PreviewEnvironment preview = load(previewId);
    preview.deleted(clock.instant());
    record(
        preview,
        AuditAction.PREVIEW_CLEANED_UP,
        Map.of("pullRequest", String.valueOf(preview.getPullRequestNumber())));
  }

  void record(PreviewEnvironment preview, AuditAction action, Map<String, String> extra) {
    Map<String, String> details = new LinkedHashMap<>();
    details.put("pullRequest", String.valueOf(preview.getPullRequestNumber()));
    details.put("branch", String.valueOf(preview.getBranchName()));
    details.putAll(extra);
    audit.recordWithUsername(
        preview.getOrganizationId(),
        null,
        SYSTEM_ACTOR,
        action,
        "preview",
        preview.getId(),
        details);
  }

  private PreviewEnvironment load(UUID previewId) {
    return repository
        .findById(previewId)
        .orElseThrow(() -> new ResourceNotFoundException("Preview", previewId));
  }

  private static String truncate(String value) {
    return value == null || value.length() <= 300 ? String.valueOf(value) : value.substring(0, 300);
  }

  /** A started, healthy preview workload. */
  public record ReadyWorkload(
      String sha,
      String imageTag,
      String workloadId,
      String workloadName,
      Integer hostPort,
      int containerPort,
      String namespace,
      String previewUrl,
      String directUrl) {}
}
