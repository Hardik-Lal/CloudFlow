package com.cloudflow.preview.service;

import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.KubernetesPreviewRuntime;
import com.cloudflow.environment.domain.DeploymentTarget;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Deletes everything a preview owns: the workload, its Kubernetes namespace (quota, policy, service
 * account and all) or its Docker volume. Safe to repeat; a failed cleanup is retried by the
 * janitor.
 */
@Component
public class PreviewCleaner {

  private static final Logger log = LoggerFactory.getLogger(PreviewCleaner.class);
  private static final long BUILD_WAIT_SECONDS = 600;

  private final PreviewStateService state;
  private final PreviewRunner runner;
  private final ContainerRuntime runtime;
  private final ObjectProvider<KubernetesPreviewRuntime> kubernetes;

  public PreviewCleaner(
      PreviewStateService state,
      PreviewRunner runner,
      ContainerRuntime runtime,
      ObjectProvider<KubernetesPreviewRuntime> kubernetes) {
    this.state = state;
    this.runner = runner;
    this.runtime = runtime;
    this.kubernetes = kubernetes;
  }

  public void cleanup(UUID previewId) {
    try {
      // A running build sees the CLEANING status at its next checkpoint and stops.
      if (!runner.awaitIdle(previewId, BUILD_WAIT_SECONDS)) {
        state.cleanupFailed(previewId, "a build did not stop in time; will retry");
        return;
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return;
    }
    var lock = runner.lockFor(previewId);
    lock.lock();
    try {
      PreviewEnvironment preview = state.get(previewId);
      if (preview.getStatus() == PreviewStatus.DELETED) {
        return;
      }
      if (preview.getWorkloadId() != null) {
        runtime.remove(preview.getWorkloadId());
      }
      if (preview.getTarget() == DeploymentTarget.KUBERNETES && preview.getNamespace() != null) {
        KubernetesPreviewRuntime cluster = kubernetes.getIfAvailable();
        if (cluster != null) {
          cluster.deleteNamespace(preview.getNamespace());
        }
      } else {
        runtime.removeVolume(PreviewRunner.volumeName(previewId));
      }
      state.deleted(previewId);
    } catch (RuntimeException e) {
      log.warn("Cleanup of preview {} failed", previewId, e);
      state.cleanupFailed(previewId, e.getMessage());
    } finally {
      lock.unlock();
    }
  }
}
