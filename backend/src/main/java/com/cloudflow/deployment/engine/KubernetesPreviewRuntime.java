package com.cloudflow.deployment.engine;

import com.cloudflow.deployment.config.KubernetesProperties;
import com.cloudflow.deployment.engine.ContainerRuntime.RuntimeFailure;
import io.fabric8.kubernetes.api.model.LimitRangeBuilder;
import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.ResourceQuotaBuilder;
import io.fabric8.kubernetes.api.model.ServiceAccountBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.IPBlock;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyEgressRuleBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyIngressRuleBuilder;
import io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicyPeerBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Preview environments on Kubernetes: every pull request gets its own namespace with a resource
 * quota, default limits, a network policy and a service account without API access, so a preview
 * cannot exhaust the cluster or reach other applications.
 */
public class KubernetesPreviewRuntime {

  public static final String PREVIEW_LABEL = "cloudflow.io/preview";
  static final String SERVICE_ACCOUNT = "preview-app";
  private static final String MANAGED_BY_LABEL = "app.kubernetes.io/managed-by";

  private final KubernetesClient client;
  private final KubernetesWorkloadRuntime workloads;
  private final KubernetesProperties properties;

  public KubernetesPreviewRuntime(
      KubernetesClient client,
      KubernetesWorkloadRuntime workloads,
      KubernetesProperties properties) {
    this.client = client;
    this.workloads = workloads;
    this.properties = properties;
  }

  /** Resource caps of one preview namespace. */
  public record Quota(String cpu, String memory, int pods) {}

  /** Sanitized namespace name, e.g. {@code cf-pr-12-shop}. */
  public static String namespaceFor(int pullRequestNumber, String projectSlug) {
    return KubernetesWorkloadRuntime.kubernetesName(
        "cf-pr-" + pullRequestNumber + "-" + projectSlug);
  }

  /** Creates (or reuses) the isolated namespace and starts the workload in it. */
  public RunningContainer deploy(
      String namespace, String previewId, ContainerSpec spec, Quota quota) {
    try {
      prepareNamespace(namespace, previewId, quota);
      return workloads.runIn(namespace, spec, SERVICE_ACCOUNT, false);
    } catch (KubernetesClientException e) {
      throw new RuntimeFailure("Could not prepare preview namespace: " + e.getMessage(), e);
    }
  }

  /** Deletes the namespace and everything in it. */
  public void deleteNamespace(String namespace) {
    try {
      client.namespaces().withName(namespace).delete();
    } catch (KubernetesClientException e) {
      throw new RuntimeFailure(
          "Could not delete namespace " + namespace + ": " + e.getMessage(), e);
    }
  }

  /** Preview namespaces that exist in the cluster, by namespace name → preview id. */
  public Map<String, String> previewNamespaces() {
    Map<String, String> namespaces = new LinkedHashMap<>();
    try {
      for (Namespace namespace : client.namespaces().withLabel(PREVIEW_LABEL).list().getItems()) {
        if (namespace.getMetadata().getDeletionTimestamp() == null) {
          namespaces.put(
              namespace.getMetadata().getName(),
              namespace.getMetadata().getLabels().get(PREVIEW_LABEL));
        }
      }
    } catch (KubernetesClientException e) {
      throw new RuntimeFailure("Could not list preview namespaces: " + e.getMessage(), e);
    }
    return namespaces;
  }

  private void prepareNamespace(String namespace, String previewId, Quota quota) {
    client
        .namespaces()
        .resource(
            new NamespaceBuilder()
                .withNewMetadata()
                .withName(namespace)
                .addToLabels(MANAGED_BY_LABEL, "cloudflow")
                .addToLabels(PREVIEW_LABEL, previewId)
                // Pod Security Admission: no privileged pods in a preview.
                .addToLabels("pod-security.kubernetes.io/enforce", "baseline")
                .endMetadata()
                .build())
        .serverSideApply();
    client
        .resourceQuotas()
        .inNamespace(namespace)
        .resource(
            new ResourceQuotaBuilder()
                .withNewMetadata()
                .withName("preview-quota")
                .endMetadata()
                .withNewSpec()
                .addToHard("limits.cpu", new Quantity(quota.cpu()))
                .addToHard("requests.cpu", new Quantity(quota.cpu()))
                .addToHard("limits.memory", new Quantity(quota.memory()))
                .addToHard("requests.memory", new Quantity(quota.memory()))
                .addToHard("pods", new Quantity(String.valueOf(quota.pods())))
                .addToHard("services", new Quantity("2"))
                .addToHard("persistentvolumeclaims", new Quantity("0"))
                .endSpec()
                .build())
        .serverSideApply();
    client
        .limitRanges()
        .inNamespace(namespace)
        .resource(
            new LimitRangeBuilder()
                .withNewMetadata()
                .withName("preview-defaults")
                .endMetadata()
                .withNewSpec()
                .addNewLimit()
                .withType("Container")
                .addToDefault("cpu", new Quantity("250m"))
                .addToDefault("memory", new Quantity("256Mi"))
                .addToDefaultRequest("cpu", new Quantity("50m"))
                .addToDefaultRequest("memory", new Quantity("64Mi"))
                .endLimit()
                .endSpec()
                .build())
        .serverSideApply();
    client
        .serviceAccounts()
        .inNamespace(namespace)
        .resource(
            new ServiceAccountBuilder()
                .withNewMetadata()
                .withName(SERVICE_ACCOUNT)
                .endMetadata()
                .withAutomountServiceAccountToken(false)
                .build())
        .serverSideApply();
    client
        .network()
        .networkPolicies()
        .inNamespace(namespace)
        .resource(networkPolicy())
        .serverSideApply();
  }

  /**
   * Ingress: from the namespace itself and from outside the cluster (the edge router and health
   * probes arrive through the NodePort), never from other applications' pods. Egress: DNS and the
   * internet, but not the cluster's pod and service networks.
   */
  private io.fabric8.kubernetes.api.model.networking.v1.NetworkPolicy networkPolicy() {
    List<String> clusterCidrs =
        Arrays.stream(properties.clusterCidrs().split(","))
            .map(String::trim)
            .filter(cidr -> !cidr.isEmpty())
            .toList();
    IPBlock outsideCluster = new IPBlock("0.0.0.0/0", clusterCidrs);
    return new NetworkPolicyBuilder()
        .withNewMetadata()
        .withName("preview-isolation")
        .endMetadata()
        .withNewSpec()
        .withNewPodSelector()
        .endPodSelector()
        .withPolicyTypes("Ingress", "Egress")
        .withIngress(
            new NetworkPolicyIngressRuleBuilder()
                .withFrom(
                    new NetworkPolicyPeerBuilder().withNewPodSelector().endPodSelector().build(),
                    new NetworkPolicyPeerBuilder().withIpBlock(outsideCluster).build())
                .build())
        .withEgress(
            new NetworkPolicyEgressRuleBuilder()
                .withTo(
                    new NetworkPolicyPeerBuilder()
                        .withNewNamespaceSelector()
                        .addToMatchLabels("kubernetes.io/metadata.name", "kube-system")
                        .endNamespaceSelector()
                        .build())
                .addNewPort()
                .withProtocol("UDP")
                .withPort(new io.fabric8.kubernetes.api.model.IntOrString(53))
                .endPort()
                .addNewPort()
                .withProtocol("TCP")
                .withPort(new io.fabric8.kubernetes.api.model.IntOrString(53))
                .endPort()
                .build(),
            new NetworkPolicyEgressRuleBuilder()
                .withTo(
                    new NetworkPolicyPeerBuilder().withNewPodSelector().endPodSelector().build(),
                    new NetworkPolicyPeerBuilder().withIpBlock(outsideCluster).build())
                .build())
        .endSpec()
        .build();
  }
}
