package com.cloudflow.preview.service;

import com.cloudflow.cicd.repository.WebhookDeliveryRepository;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.KubernetesPreviewRuntime;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.repository.PreviewEnvironmentRepository;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reliable cleanup for what webhooks miss: expired previews, retries of failed cleanups, and
 * orphaned preview namespaces or containers that no live preview owns.
 */
@Component
public class PreviewJanitor {

  private static final Logger log = LoggerFactory.getLogger(PreviewJanitor.class);
  private static final int DELIVERY_RETENTION_DAYS = 30;

  private final PreviewEnvironmentRepository repository;
  private final PreviewService previews;
  private final PreviewStateService state;
  private final ContainerRuntime runtime;
  private final ObjectProvider<KubernetesPreviewRuntime> kubernetes;
  private final WebhookDeliveryRepository deliveries;
  private final Clock clock;

  public PreviewJanitor(
      PreviewEnvironmentRepository repository,
      PreviewService previews,
      PreviewStateService state,
      ContainerRuntime runtime,
      ObjectProvider<KubernetesPreviewRuntime> kubernetes,
      WebhookDeliveryRepository deliveries,
      Clock clock) {
    this.repository = repository;
    this.previews = previews;
    this.state = state;
    this.runtime = runtime;
    this.kubernetes = kubernetes;
    this.deliveries = deliveries;
    this.clock = clock;
  }

  /** Builds interrupted by a restart cannot resume; they are marked failed (redeploy retries). */
  @EventListener(ApplicationReadyEvent.class)
  public void failInterruptedBuilds() {
    for (PreviewEnvironment preview : repository.findAllByStatusIn(PreviewStatus.WORKING)) {
      state.fail(
          preview.getId(),
          null,
          "Interrupted because CloudFlow restarted during the build; redeploy to try again",
          preview.getLogTail());
    }
  }

  @Scheduled(
      fixedDelayString = "${cloudflow.preview.cleanup-interval:5m}",
      initialDelayString = "${cloudflow.preview.cleanup-initial-delay:1m}")
  public void sweep() {
    cleanupExpired();
    retryFailedCleanups();
    removeOrphans();
    try {
      deliveries.deleteOlderThanDays(DELIVERY_RETENTION_DAYS);
    } catch (RuntimeException e) {
      log.debug("Could not prune webhook deliveries: {}", e.getMessage());
    }
  }

  void cleanupExpired() {
    for (PreviewEnvironment preview :
        repository.findAllByStatusNotAndExpiresAtBefore(PreviewStatus.DELETED, clock.instant())) {
      if (preview.getStatus() != PreviewStatus.CLEANING) {
        log.info("Preview {} (PR #{}) expired", preview.getId(), preview.getPullRequestNumber());
        previews.cleanupInternal(preview.getId());
      }
    }
  }

  void retryFailedCleanups() {
    for (PreviewEnvironment preview : repository.findAllByStatus(PreviewStatus.CLEANING)) {
      previews.cleanupInternal(preview.getId());
    }
  }

  void removeOrphans() {
    Set<String> live =
        repository.findAllByStatusNot(PreviewStatus.DELETED).stream()
            .map(preview -> preview.getId().toString())
            .collect(Collectors.toSet());
    KubernetesPreviewRuntime cluster = kubernetes.getIfAvailable();
    if (cluster != null) {
      try {
        for (Map.Entry<String, String> namespace : cluster.previewNamespaces().entrySet()) {
          if (!live.contains(namespace.getValue())) {
            log.info("Deleting orphaned preview namespace {}", namespace.getKey());
            cluster.deleteNamespace(namespace.getKey());
          }
        }
      } catch (RuntimeException e) {
        log.warn("Could not check preview namespaces: {}", e.getMessage());
      }
    }
    try {
      for (Map.Entry<String, String> container :
          runtime.containersWithLabel("cloudflow.preview").entrySet()) {
        if (!live.contains(container.getValue())) {
          log.info("Removing orphaned preview container {}", container.getKey());
          runtime.remove(container.getKey());
          runtime.removeVolume(PreviewRunner.volumeName(UUID.fromString(container.getValue())));
        }
      }
    } catch (RuntimeException e) {
      log.debug("Could not check preview containers: {}", e.getMessage());
    }
  }
}
