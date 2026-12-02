package com.cloudflow.autoscaling.kubernetes;

import java.util.Optional;

/** The Kubernetes calls autoscaling needs (an interface so tests can replace the cluster). */
public interface HpaOperations {

  boolean deploymentExists(String namespace, String deployment);

  void apply(
      String namespace,
      String hpaName,
      String deployment,
      int minReplicas,
      int maxReplicas,
      int cpuTargetPercent,
      Integer memoryTargetPercent);

  Optional<HpaStatus> status(String namespace, String hpaName);

  void delete(String namespace, String hpaName);

  void scale(String namespace, String deployment, int replicas);

  /** Whether the cluster serves resource metrics (Metrics Server). */
  boolean metricsAvailable();
}
