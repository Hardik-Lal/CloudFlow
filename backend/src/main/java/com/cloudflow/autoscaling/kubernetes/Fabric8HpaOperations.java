package com.cloudflow.autoscaling.kubernetes;

import io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscaler;
import io.fabric8.kubernetes.api.model.autoscaling.v2.HorizontalPodAutoscalerBuilder;
import io.fabric8.kubernetes.api.model.autoscaling.v2.MetricSpec;
import io.fabric8.kubernetes.api.model.autoscaling.v2.MetricSpecBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * HPA objects through the Fabric8 client: {@code autoscaling/v2}, CPU utilization first (memory
 * optional), and a scale-down stabilization window so replicas do not flap.
 */
public class Fabric8HpaOperations implements HpaOperations {

  static final int SCALE_DOWN_STABILIZATION_SECONDS = 60;

  private final KubernetesClient client;

  public Fabric8HpaOperations(KubernetesClient client) {
    this.client = client;
  }

  @Override
  public boolean deploymentExists(String namespace, String deployment) {
    return client.apps().deployments().inNamespace(namespace).withName(deployment).get() != null;
  }

  @Override
  public void apply(
      String namespace,
      String hpaName,
      String deployment,
      int minReplicas,
      int maxReplicas,
      int cpuTargetPercent,
      Integer memoryTargetPercent) {
    List<MetricSpec> metrics = new ArrayList<>();
    metrics.add(resourceMetric("cpu", cpuTargetPercent));
    if (memoryTargetPercent != null) {
      metrics.add(resourceMetric("memory", memoryTargetPercent));
    }
    HorizontalPodAutoscaler hpa =
        new HorizontalPodAutoscalerBuilder()
            .withNewMetadata()
            .withName(hpaName)
            .addToLabels("app.kubernetes.io/managed-by", "cloudflow")
            .endMetadata()
            .withNewSpec()
            .withNewScaleTargetRef()
            .withApiVersion("apps/v1")
            .withKind("Deployment")
            .withName(deployment)
            .endScaleTargetRef()
            .withMinReplicas(minReplicas)
            .withMaxReplicas(maxReplicas)
            .withMetrics(metrics)
            .withNewBehavior()
            .withNewScaleDown()
            .withStabilizationWindowSeconds(SCALE_DOWN_STABILIZATION_SECONDS)
            .endScaleDown()
            .withNewScaleUp()
            .withStabilizationWindowSeconds(0)
            .endScaleUp()
            .endBehavior()
            .endSpec()
            .build();
    client
        .autoscaling()
        .v2()
        .horizontalPodAutoscalers()
        .inNamespace(namespace)
        .resource(hpa)
        .forceConflicts()
        .serverSideApply();
  }

  @Override
  public Optional<HpaStatus> status(String namespace, String hpaName) {
    HorizontalPodAutoscaler hpa =
        client
            .autoscaling()
            .v2()
            .horizontalPodAutoscalers()
            .inNamespace(namespace)
            .withName(hpaName)
            .get();
    if (hpa == null || hpa.getStatus() == null) {
      return Optional.ofNullable(hpa)
          .map(found -> new HpaStatus(null, null, null, null, List.of()));
    }
    var status = hpa.getStatus();
    Integer cpu = null;
    if (status.getCurrentMetrics() != null) {
      for (var metric : status.getCurrentMetrics()) {
        if (metric.getResource() != null
            && "cpu".equals(metric.getResource().getName())
            && metric.getResource().getCurrent() != null) {
          cpu = metric.getResource().getCurrent().getAverageUtilization();
        }
      }
    }
    List<HpaStatus.Condition> conditions = new ArrayList<>();
    if (status.getConditions() != null) {
      status
          .getConditions()
          .forEach(
              c ->
                  conditions.add(
                      new HpaStatus.Condition(
                          c.getType(), c.getStatus(), c.getReason(), c.getMessage())));
    }
    return Optional.of(
        new HpaStatus(
            status.getCurrentReplicas(),
            status.getDesiredReplicas(),
            cpu,
            parse(status.getLastScaleTime()),
            conditions));
  }

  @Override
  public void delete(String namespace, String hpaName) {
    client
        .autoscaling()
        .v2()
        .horizontalPodAutoscalers()
        .inNamespace(namespace)
        .withName(hpaName)
        .delete();
  }

  @Override
  public void scale(String namespace, String deployment, int replicas) {
    if (deploymentExists(namespace, deployment)) {
      client.apps().deployments().inNamespace(namespace).withName(deployment).scale(replicas);
    }
  }

  @Override
  public boolean metricsAvailable() {
    try {
      return !client.top().nodes().metrics().getItems().isEmpty();
    } catch (KubernetesClientException e) {
      return false;
    }
  }

  private static MetricSpec resourceMetric(String name, int utilization) {
    return new MetricSpecBuilder()
        .withType("Resource")
        .withNewResource()
        .withName(name)
        .withNewTarget()
        .withType("Utilization")
        .withAverageUtilization(utilization)
        .endTarget()
        .endResource()
        .build();
  }

  private static Instant parse(String value) {
    try {
      return value == null ? null : Instant.parse(value);
    } catch (DateTimeParseException e) {
      return null;
    }
  }
}
