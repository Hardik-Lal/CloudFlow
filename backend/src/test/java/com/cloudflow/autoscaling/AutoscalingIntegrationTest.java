package com.cloudflow.autoscaling;

import static com.cloudflow.support.TestApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cloudflow.autoscaling.kubernetes.HpaOperations;
import com.cloudflow.autoscaling.kubernetes.HpaStatus;
import com.cloudflow.autoscaling.service.AutoscalingSync;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.domain.DeploymentStatus;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.ContainerSpec;
import com.cloudflow.deployment.engine.ContainerState;
import com.cloudflow.deployment.engine.HealthChecker;
import com.cloudflow.deployment.engine.HealthProbe;
import com.cloudflow.deployment.engine.RunningContainer;
import com.cloudflow.deployment.repository.DeploymentRepository;
import com.cloudflow.support.IntegrationTest;
import com.cloudflow.support.TestApi;
import com.cloudflow.support.TestProjects;
import com.cloudflow.support.TestProjects.TestProject;
import com.cloudflow.support.TestUsers;
import com.cloudflow.support.TestUsers.TestUser;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Autoscaling policy rules and HPA management, with the Kubernetes calls mocked. */
@IntegrationTest
class AutoscalingIntegrationTest {

  private static final String WORKLOAD = "cf-app-staging-1";

  @Autowired private TestApi api;
  @Autowired private TestUsers users;
  @Autowired private TestProjects projects;
  @Autowired private ContainerRuntime runtime;
  @Autowired private HealthChecker healthChecker;
  @Autowired private HpaOperations hpa;
  @Autowired private AutoscalingSync sync;
  @Autowired private DeploymentRepository deployments;

  private TestUser owner;
  private String orgId;
  private String envId;

  @BeforeEach
  void setUp() {
    owner = users.create("owner");
    orgId = api.createOrganization(owner);
    TestProject project =
        projects.createWithSource(
            owner, orgId, Map.of("app.py", "print('hi')", "requirements.txt", "flask"));
    envId =
        read(
            api.post(
                owner,
                "/api/v1/projects/" + project.id() + "/environments",
                "{\"type\":\"STAGING\"}"),
            "$.id");
    when(runtime.build(any(Path.class), any(Path.class), anyString(), any()))
        .thenReturn("sha256:" + "d".repeat(64));
    // The workload id has the shape the Kubernetes runtime gives it.
    when(runtime.run(any(ContainerSpec.class)))
        .thenReturn(new RunningContainer("k8s:cloudflow-apps/" + WORKLOAD, WORKLOAD, 30001));
    when(runtime.inspect(anyString()))
        .thenReturn(new ContainerState(true, true, "running", null, 0, Instant.now()));
    when(runtime.imageExists(anyString())).thenReturn(true);
    when(runtime.tailLogs(anyString(), anyInt())).thenReturn(List.of());
    when(healthChecker.probe(any())).thenReturn(new HealthProbe(true, 200, 5, null));
    when(hpa.deploymentExists("cloudflow-apps", WORKLOAD)).thenReturn(true);
    when(hpa.metricsAvailable()).thenReturn(true);
  }

  @Test
  void dockerEnvironmentsCannotAutoscale() {
    MvcTestResult result = put(owner, 1, 3, 70);
    assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("Kubernetes");
    assertThat(api.get(owner, "/api/v1/environments/" + envId + "/autoscaling"))
        .bodyJson()
        .extractingPath("$.available")
        .isEqualTo(false);
  }

  @Test
  void appliesTheHpaAndRecordsScaling() {
    deploy();
    useKubernetesTarget();

    assertThat(put(owner, 3, 2, 70)).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(put(owner, 0, 2, 70)).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(put(owner, 1, 3, 99)).hasStatus(HttpStatus.BAD_REQUEST);

    MvcTestResult applied = put(owner, 1, 4, 60);
    assertThat(applied).hasStatusOk();
    assertThat(applied).bodyJson().extractingPath("$.syncStatus").isEqualTo("APPLIED");
    assertThat(applied).bodyJson().extractingPath("$.workloadName").isEqualTo(WORKLOAD);
    String hpaName = "cf-hpa-" + envId;
    verify(hpa)
        .apply(eq("cloudflow-apps"), eq(hpaName), eq(WORKLOAD), eq(1), eq(4), eq(60), isNull());

    // Load arrives: the HPA scales from 1 to 3 replicas.
    when(hpa.status("cloudflow-apps", hpaName))
        .thenReturn(Optional.of(new HpaStatus(1, 1, 10, null, List.of())))
        .thenReturn(Optional.of(new HpaStatus(1, 3, 140, Instant.now(), List.of())));
    sync.syncAll();
    sync.syncAll();

    MvcTestResult state = api.get(owner, "/api/v1/environments/" + envId + "/autoscaling");
    assertThat(state).bodyJson().extractingPath("$.desiredReplicas").isEqualTo(3);
    assertThat(state).bodyJson().extractingPath("$.currentCpuPercent").isEqualTo(140);
    MvcTestResult events = api.get(owner, "/api/v1/environments/" + envId + "/autoscaling/events");
    assertThat(events).bodyJson().extractingPath("$[0].source").isEqualTo("HPA");
    assertThat(events)
        .bodyJson()
        .extractingPath("$[0].reason")
        .asString()
        .startsWith("Scaled up to 3");

    // Disabling removes the HPA and returns to one replica.
    MvcTestResult disabled = api.delete(owner, "/api/v1/environments/" + envId + "/autoscaling");
    assertThat(disabled).hasStatusOk();
    assertThat(disabled).bodyJson().extractingPath("$.enabled").isEqualTo(false);
    verify(hpa).delete("cloudflow-apps", hpaName);
    verify(hpa).scale("cloudflow-apps", WORKLOAD, 1);
  }

  @Test
  void waitsForADeploymentAndNeedsPermission() {
    useKubernetesTarget();
    MvcTestResult saved = put(owner, 2, 5, 70);
    assertThat(saved).hasStatusOk();
    assertThat(saved).bodyJson().extractingPath("$.syncStatus").isEqualTo("WAITING");

    TestUser viewer = api.addMember(owner, orgId, "VIEWER");
    assertThat(put(viewer, 1, 2, 70)).hasStatus(HttpStatus.FORBIDDEN);
  }

  private void deploy() {
    String id =
        read(api.post(owner, "/api/v1/environments/" + envId + "/deployments", "{}"), "$.id");
    Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
    while (Instant.now().isBefore(deadline)) {
      Deployment deployment = deployments.findById(UUID.fromString(id)).orElseThrow();
      if (!deployment.getStatus().isInProgress()) {
        assertThat(deployment.getStatus()).isEqualTo(DeploymentStatus.SUCCEEDED);
        return;
      }
      try {
        Thread.sleep(25);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }
    throw new AssertionError("Deployment did not finish");
  }

  /** Saving a target is allowed even where it cannot be deployed yet. */
  private void useKubernetesTarget() {
    assertThat(
            api.put(
                owner,
                "/api/v1/environments/" + envId + "/config",
                """
                {"template":"PYTHON","runtimeVersion":"3.12","startCommand":"python app.py",
                 "dockerfilePath":"Dockerfile","containerPort":8000,"healthCheckPath":"/",
                 "target":"KUBERNETES"}
                """))
        .hasStatusOk();
  }

  private MvcTestResult put(TestUser user, int min, int max, int cpu) {
    return api.put(
        user,
        "/api/v1/environments/" + envId + "/autoscaling",
        "{\"minReplicas\":%d,\"maxReplicas\":%d,\"cpuTargetPercent\":%d}".formatted(min, max, cpu));
  }
}
