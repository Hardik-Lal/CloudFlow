package com.cloudflow.preview.service;

import com.cloudflow.environment.domain.DeploymentTarget;
import java.util.UUID;

/** What one preview build works on, read when the build starts. */
public record PreviewJob(
    UUID previewId,
    UUID organizationId,
    UUID projectId,
    UUID baseEnvironmentId,
    int pullRequestNumber,
    String commitSha,
    DeploymentTarget target,
    UUID actingUserId) {}
