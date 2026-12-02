package com.cloudflow.preview.domain;

import com.cloudflow.common.persistence.BaseEntity;
import com.cloudflow.environment.domain.DeploymentTarget;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** A temporary deployment of one pull request, isolated from the project's environments. */
@Entity
@Table(name = "preview_environments")
public class PreviewEnvironment extends BaseEntity {

  private static final int MAX_LOG_TAIL = 8_000;

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  private UUID baseEnvironmentId;

  @Column(nullable = false, updatable = false)
  private int pullRequestNumber;

  private String pullRequestTitle;
  private String pullRequestUrl;
  private String authorLogin;

  @Column(nullable = false)
  private String branchName;

  @Column(nullable = false, length = 40)
  private String commitSha;

  @Column(length = 40)
  private String deployedCommitSha;

  private String namespace;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private DeploymentTarget target;

  private String imageTag;
  private String workloadId;
  private String workloadName;
  private Integer hostPort;
  private Integer containerPort;
  private String previewUrl;
  private String directUrl;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private PreviewStatus status;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private CleanupStatus cleanupStatus = CleanupStatus.NONE;

  private String errorSummary;
  private String logTail;
  private UUID triggeredBy;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private PreviewTriggerSource triggerSource;

  @Column(nullable = false)
  private Instant lastActivityAt;

  @Column(nullable = false)
  private Instant expiresAt;

  private Instant readyAt;
  private Instant deletedAt;

  protected PreviewEnvironment() {}

  public PreviewEnvironment(
      UUID organizationId,
      UUID projectId,
      int pullRequestNumber,
      PreviewTriggerSource triggerSource) {
    this.organizationId = organizationId;
    this.projectId = projectId;
    this.pullRequestNumber = pullRequestNumber;
    this.triggerSource = triggerSource;
    this.status = PreviewStatus.QUEUED;
    this.target = DeploymentTarget.DOCKER;
  }

  /** Points the preview at a (new) head commit and queues a build; extends the expiry. */
  public void requestCommit(
      String branch,
      String sha,
      String title,
      String url,
      String author,
      UUID baseEnvironmentId,
      DeploymentTarget target,
      UUID triggeredBy,
      Instant now,
      Duration ttl) {
    this.branchName = branch;
    this.commitSha = sha;
    this.pullRequestTitle = title;
    this.pullRequestUrl = url;
    this.authorLogin = author;
    this.baseEnvironmentId = baseEnvironmentId;
    if (workloadId == null) {
      this.target = target;
    }
    this.triggeredBy = triggeredBy;
    this.status = PreviewStatus.QUEUED;
    this.cleanupStatus = CleanupStatus.NONE;
    this.errorSummary = null;
    this.deletedAt = null;
    touch(now, ttl);
  }

  public void touch(Instant now, Duration ttl) {
    this.lastActivityAt = now;
    this.expiresAt = now.plus(ttl);
  }

  public void advance(PreviewStatus next, String logTail) {
    this.status = next;
    setLogTail(logTail);
  }

  /**
   * The new workload is healthy.
   *
   * @return the workload it replaces (a previous commit), if any
   */
  public String ready(
      String sha,
      String imageTag,
      String workloadId,
      String workloadName,
      Integer hostPort,
      int containerPort,
      String namespace,
      String previewUrl,
      String directUrl,
      String logTail,
      Instant now) {
    String previous = workloadId.equals(this.workloadId) ? null : this.workloadId;
    this.deployedCommitSha = sha;
    this.imageTag = imageTag;
    this.workloadId = workloadId;
    this.workloadName = workloadName;
    this.hostPort = hostPort;
    this.containerPort = containerPort;
    this.namespace = namespace;
    this.previewUrl = previewUrl;
    this.directUrl = directUrl;
    this.status = PreviewStatus.READY;
    this.errorSummary = null;
    this.readyAt = now;
    setLogTail(logTail);
    return previous;
  }

  public void fail(String reason, String logTail) {
    this.status = PreviewStatus.FAILED;
    this.errorSummary = reason;
    setLogTail(logTail);
  }

  public void startCleanup() {
    this.status = PreviewStatus.CLEANING;
    this.cleanupStatus = CleanupStatus.PENDING;
  }

  public void cleanupFailed(String reason) {
    this.cleanupStatus = CleanupStatus.FAILED;
    this.errorSummary = "Cleanup failed: " + reason;
  }

  public void deleted(Instant now) {
    this.status = PreviewStatus.DELETED;
    this.cleanupStatus = CleanupStatus.DONE;
    this.workloadId = null;
    this.workloadName = null;
    this.hostPort = null;
    this.previewUrl = null;
    this.directUrl = null;
    this.deletedAt = now;
  }

  public boolean isExpired(Instant now) {
    return expiresAt.isBefore(now);
  }

  private void setLogTail(String tail) {
    if (tail != null) {
      this.logTail =
          tail.length() > MAX_LOG_TAIL ? tail.substring(tail.length() - MAX_LOG_TAIL) : tail;
    }
  }

  public UUID getOrganizationId() {
    return organizationId;
  }

  public UUID getProjectId() {
    return projectId;
  }

  public UUID getBaseEnvironmentId() {
    return baseEnvironmentId;
  }

  public int getPullRequestNumber() {
    return pullRequestNumber;
  }

  public String getPullRequestTitle() {
    return pullRequestTitle;
  }

  public String getPullRequestUrl() {
    return pullRequestUrl;
  }

  public String getAuthorLogin() {
    return authorLogin;
  }

  public String getBranchName() {
    return branchName;
  }

  public String getCommitSha() {
    return commitSha;
  }

  public String getDeployedCommitSha() {
    return deployedCommitSha;
  }

  public String getNamespace() {
    return namespace;
  }

  public DeploymentTarget getTarget() {
    return target;
  }

  public String getImageTag() {
    return imageTag;
  }

  public String getWorkloadId() {
    return workloadId;
  }

  public String getWorkloadName() {
    return workloadName;
  }

  public Integer getHostPort() {
    return hostPort;
  }

  public Integer getContainerPort() {
    return containerPort;
  }

  public String getPreviewUrl() {
    return previewUrl;
  }

  public String getDirectUrl() {
    return directUrl;
  }

  public PreviewStatus getStatus() {
    return status;
  }

  public CleanupStatus getCleanupStatus() {
    return cleanupStatus;
  }

  public String getErrorSummary() {
    return errorSummary;
  }

  public String getLogTail() {
    return logTail;
  }

  public UUID getTriggeredBy() {
    return triggeredBy;
  }

  public PreviewTriggerSource getTriggerSource() {
    return triggerSource;
  }

  public Instant getLastActivityAt() {
    return lastActivityAt;
  }

  public Instant getExpiresAt() {
    return expiresAt;
  }

  public Instant getReadyAt() {
    return readyAt;
  }

  public Instant getDeletedAt() {
    return deletedAt;
  }
}
