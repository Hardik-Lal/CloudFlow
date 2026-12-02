package com.cloudflow.cost;

import static com.cloudflow.support.TestApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.cloudflow.assistant.client.AiServiceClient;
import com.cloudflow.common.exception.ExternalServiceException;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.ContainerSpec;
import com.cloudflow.deployment.engine.ContainerState;
import com.cloudflow.deployment.engine.HealthChecker;
import com.cloudflow.deployment.engine.HealthProbe;
import com.cloudflow.deployment.engine.RunningContainer;
import com.cloudflow.deployment.repository.DeploymentRepository;
import com.cloudflow.monitoring.prometheus.PrometheusClient;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Estimates from the seeded AWS catalog and recommendations from (mocked) Prometheus usage. */
@IntegrationTest
class CostIntegrationTest {

  private static final double MB = 1024 * 1024;

  @Autowired private TestApi api;
  @Autowired private TestUsers users;
  @Autowired private TestProjects projects;
  @Autowired private ContainerRuntime runtime;
  @Autowired private HealthChecker healthChecker;
  @Autowired private PrometheusClient prometheus;
  @Autowired private AiServiceClient ai;
  @Autowired private DeploymentRepository deployments;

  private TestUser owner;
  private String orgId;
  private TestProject project;

  @BeforeEach
  void setUp() {
    owner = users.create("owner");
    orgId = api.createOrganization(owner);
    project =
        projects.createWithSource(
            owner, orgId, Map.of("app.py", "print('hi')", "requirements.txt", "flask"));
    String envId =
        read(
            api.post(
                owner,
                "/api/v1/projects/" + project.id() + "/environments",
                "{\"type\":\"STAGING\"}"),
            "$.id");
    api.put(
        owner,
        "/api/v1/environments/" + envId + "/config",
        """
        {"template":"PYTHON","runtimeVersion":"3.12","startCommand":"python app.py",
         "dockerfilePath":"Dockerfile","containerPort":8000,"healthCheckPath":"/",
         "cpuLimit":1.00,"memoryLimitMb":512}
        """);
    when(runtime.build(any(Path.class), any(Path.class), anyString(), any()))
        .thenReturn("sha256:" + "e".repeat(64));
    when(runtime.run(any(ContainerSpec.class)))
        .thenReturn(new RunningContainer("cost-" + UUID.randomUUID(), "cost-app", 35000));
    when(runtime.inspect(anyString()))
        .thenReturn(new ContainerState(true, true, "running", null, 0, Instant.now()));
    when(runtime.imageExists(anyString())).thenReturn(true);
    when(runtime.tailLogs(anyString(), anyInt())).thenReturn(List.of());
    when(healthChecker.probe(any())).thenReturn(new HealthProbe(true, 200, 5, null));
    // 48 h of samples: P95 CPU 5 % of a core (peak 8 %), P95 memory 100 MB (peak 120 MB).
    when(prometheus.instant(anyString()))
        .thenAnswer(
            invocation -> {
              String q = invocation.getArgument(0);
              boolean cpu = q.contains("cpu_usage");
              if (q.contains("count_over_time")) {
                return Optional.of(48 * 240.0);
              }
              if (q.contains("quantile_over_time")) {
                return Optional.of(cpu ? 5.0 : 100 * MB);
              }
              if (q.contains("max_over_time")) {
                return Optional.of(cpu ? 8.0 : 120 * MB);
              }
              return Optional.of(cpu ? 2.5 : 80 * MB);
            });

    String deploymentId =
        read(api.post(owner, "/api/v1/environments/" + envId + "/deployments", "{}"), "$.id");
    Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
    Deployment deployment;
    do {
      deployment = deployments.findById(UUID.fromString(deploymentId)).orElseThrow();
    } while (deployment.getStatus().isInProgress() && Instant.now().isBefore(deadline));
  }

  @Test
  void estimatesCostsAndRecommendsRightSizing() {
    MvcTestResult costs = api.get(owner, "/api/v1/projects/" + project.id() + "/costs");
    assertThat(costs).hasStatusOk();
    // 1 vCPU × 0.04048 × 730 = 29.5504; 0.5 GB × 0.004445 × 730 = 1.6224; 1 GB × 0.08 = 0.08
    assertThat(costs).bodyJson().extractingPath("$.totalMonthly").isEqualTo(31.25);
    assertThat(costs).bodyJson().extractingPath("$.items[0].cpuCost").isEqualTo(29.55);
    assertThat(costs).bodyJson().extractingPath("$.items[0].memoryCost").isEqualTo(1.62);
    assertThat(costs)
        .bodyJson()
        .extractingPath("$.estimateNotice")
        .asString()
        .contains("not provider-billed");
    assertThat(costs)
        .bodyJson()
        .extractingPath("$.recommendations[*].type")
        .asArray()
        .containsExactlyInAnyOrder("CPU_RIGHTSIZE", "MEMORY_RIGHTSIZE");

    // Recalculating refreshes the same recommendations instead of duplicating them.
    MvcTestResult again =
        api.post(owner, "/api/v1/projects/" + project.id() + "/costs/recalculate", "{}");
    assertThat(again).bodyJson().extractingPath("$.recommendations.length()").isEqualTo(2);

    MvcTestResult summary = api.get(owner, "/api/v1/organizations/" + orgId + "/costs/summary");
    assertThat(summary).hasStatusOk();
    assertThat(summary).bodyJson().extractingPath("$.projects[0].openRecommendations").isEqualTo(2);
  }

  @Test
  void recommendationsAreReviewedByPeople() {
    api.get(owner, "/api/v1/projects/" + project.id() + "/costs");
    MvcTestResult list =
        api.get(owner, "/api/v1/projects/" + project.id() + "/cost-recommendations");
    String id = read(list, "$[0].id");

    when(ai.explainCost(any())).thenThrow(new ExternalServiceException("AI service", "off"));
    MvcTestResult explained =
        api.post(owner, "/api/v1/cost-recommendations/" + id + "/explain", "{}");
    assertThat(explained).hasStatusOk();
    assertThat(explained).bodyJson().extractingPath("$.explanationMode").isEqualTo("RULES");
    assertThat(explained)
        .bodyJson()
        .extractingPath("$.explanation")
        .asString()
        .contains("modeled range");

    TestUser viewer = api.addMember(owner, orgId, "VIEWER");
    assertThat(
            api.post(
                viewer,
                "/api/v1/cost-recommendations/" + id + "/review",
                "{\"decision\":\"ACCEPT\"}"))
        .hasStatus4xxClientError();

    MvcTestResult dismissed =
        api.post(
            owner,
            "/api/v1/cost-recommendations/" + id + "/review",
            "{\"decision\":\"DISMISS\",\"note\":\"Peak season soon\"}");
    assertThat(dismissed).hasStatusOk();
    assertThat(dismissed).bodyJson().extractingPath("$.status").isEqualTo("DISMISSED");
    assertThat(dismissed).bodyJson().extractingPath("$.reviewedBy").isEqualTo(owner.username());
    assertThat(
            api.post(
                owner,
                "/api/v1/cost-recommendations/" + id + "/review",
                "{\"decision\":\"ACCEPT\"}"))
        .hasStatus4xxClientError();

    // A dismissed recommendation is not raised again on the next calculation.
    api.post(owner, "/api/v1/projects/" + project.id() + "/costs/recalculate", "{}");
    assertThat(api.get(owner, "/api/v1/projects/" + project.id() + "/cost-recommendations"))
        .bodyJson()
        .extractingPath("$[?(@.status == 'OPEN')].id")
        .asArray()
        .hasSize(1);
  }
}
