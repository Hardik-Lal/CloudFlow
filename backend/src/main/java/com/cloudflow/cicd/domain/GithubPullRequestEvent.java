package com.cloudflow.cicd.domain;

import java.util.List;
import java.util.UUID;

/**
 * A verified, first-time {@code pull_request} webhook for repositories linked to CloudFlow
 * projects. Published inside the webhook request so listeners can record state in the same
 * transaction; long work must be dispatched asynchronously.
 *
 * @param action GitHub action: opened, reopened, synchronize, closed, …
 */
public record GithubPullRequestEvent(
    String deliveryId,
    String action,
    List<UUID> projectIds,
    int number,
    String title,
    String htmlUrl,
    String authorLogin,
    String headBranch,
    String headSha,
    boolean merged) {}
