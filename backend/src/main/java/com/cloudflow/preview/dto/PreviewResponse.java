package com.cloudflow.preview.dto;

import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.preview.domain.CleanupStatus;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.domain.PreviewTriggerSource;
import java.time.Instant;
import java.util.UUID;

/**
 * @param url the preview's address; only set once the preview is ready (or still serving an older
 *     commit while a newer one builds)
 */
public record PreviewResponse(
    UUID id,
    UUID projectId,
    int pullRequestNumber,
    String pullRequestTitle,
    String pullRequestUrl,
    String authorLogin,
    String branch,
    String commitSha,
    String deployedCommitSha,
    PreviewStatus status,
    CleanupStatus cleanupStatus,
    DeploymentTarget target,
    String namespace,
    String imageTag,
    String url,
    String directUrl,
    String errorSummary,
    String logTail,
    PreviewTriggerSource triggerSource,
    Instant createdAt,
    Instant updatedAt,
    Instant lastActivityAt,
    Instant expiresAt,
    Instant readyAt,
    Instant deletedAt) {

  public static PreviewResponse from(PreviewEnvironment preview) {
    return new PreviewResponse(
        preview.getId(),
        preview.getProjectId(),
        preview.getPullRequestNumber(),
        preview.getPullRequestTitle(),
        preview.getPullRequestUrl(),
        preview.getAuthorLogin(),
        preview.getBranchName(),
        preview.getCommitSha(),
        preview.getDeployedCommitSha(),
        preview.getStatus(),
        preview.getCleanupStatus(),
        preview.getTarget(),
        preview.getNamespace(),
        preview.getImageTag(),
        preview.getPreviewUrl(),
        preview.getDirectUrl(),
        preview.getErrorSummary(),
        preview.getLogTail(),
        preview.getTriggerSource(),
        preview.getCreatedAt(),
        preview.getUpdatedAt(),
        preview.getLastActivityAt(),
        preview.getExpiresAt(),
        preview.getReadyAt(),
        preview.getDeletedAt());
  }
}
