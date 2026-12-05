package com.cloudflow.canary;

import static com.cloudflow.support.TestApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.canary.repository.CanaryRolloutRepository;
import com.cloudflow.canary.service.CanaryStepper;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.domain.DeploymentStatus;
import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.ContainerSpec;
import com.cloudflow.deployment.engine.ContainerState;
import com.cloudflow.deployment.engine.HealthChecker;
import com.cloudflow.deployment.engine.HealthProbe;
import com.cloudflow.deployment.engine.RunningContainer;
import com.cloudflow.deployment.repository.DeploymentRepository;
import com.cloudflow.edge.service.EdgeNames;
import com.cloudflow.edge.service.EdgeRouterClient;
import com.cloudflow.monitoring.prometheus.PrometheusClient;
import com.cloudflow.monitoring.prometheus.PrometheusClient.PrometheusUnavailableException;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Canary rollouts against mocked metrics and router. The test drives the stepper itself (the
 * scheduler is off in tests); observation windows are real time, so stages use 10 s.
 */
@IntegrationTest
class CanaryIntegrationTest {

  @Autowired private TestApi api;
  @Autowired private TestUsers users;
  @Autowired private TestProjects projects;
  @Autowired private ContainerRuntime runtime;
  @Autowired private HealthChecker healthChecker;
  @Autowired private PrometheusClient prometheus;
  @Autowired private EdgeRouterClient router;
  @Autowired private CanaryStepper stepper;
  @Autowired private CanaryRolloutRepository rollouts;
  @Autowired private DeploymentRepository deployments;

  private final AtomicInteger containers = new AtomicInteger();
  private TestUser owner;
  private TestProject project;
  private String envId;
  private String stableContainer;

  /** Canary requests and failures reported by "Prometheus" for the current test. */
  private volatile double canaryRequests = 200;

  private volatile double canaryErrors = 0;

  @BeforeEach
  void setUp() {
    owner = users.create("owner");
    String orgId = api.createOrganization(owner);
    project =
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
        .thenReturn("sha256:" + "c".repeat(64));
    when(runtime.run(any(ContainerSpec.class)))
        .thenAnswer(
            invocation -> {
              ContainerSpec spec = invocation.getArgument(0);
              return new RunningContainer(
                  "canary-test-" + containers.incrementAndGet(), spec.name(), 34000);
            });
    when(runtime.inspect(anyString()))
        .thenReturn(new ContainerState(true, true, "running", null, 0, Instant.now()));
    when(runtime.imageExists(anyString())).thenReturn(true);
    when(runtime.tailLogs(anyString(), anyInt())).thenReturn(List.of("GET / 500"));
    when(healthChecker.probe(any())).thenReturn(new HealthProbe(true, 200, 5, null));

    // The router reports whatever weights the active rollout asks for.
    UUID environment = UUID.fromString(envId);
    when(router.appliedWeights(EdgeNames.environmentRoute(environment)))
        .thenAnswer(
            invocation -> {
              Optional<CanaryRollout> active = active();
              int canary = active.map(CanaryRollout::getCanaryWeight).orElse(0);
              return Optional.of(
                  Map.of(
                      EdgeNames.canaryService(environment),
                      canary,
                      EdgeNames.stableService(environment),
                      100 - canary));
            });
    String canaryLabel = EdgeNames.metricLabel(EdgeNames.canaryService(environment));
    when(prometheus.instant(argThat(q -> q != null && q.contains(canaryLabel))))
        .thenAnswer(
            invocation -> {
              String query = invocation.getArgument(0);
              if (query.startsWith("histogram_quantile")) {
                return Optional.of(0.04);
              }
              return Optional.of(query.contains("5..") ? canaryErrors : canaryRequests);
            });

    // A stable version to compare against.
    String stableId =
        read(api.post(owner, "/api/v1/environments/" + envId + "/deployments", "{}"), "$.id");
    Deployment stable = awaitDeployment(stableId, d -> !d.getStatus().isInProgress());
    assertThat(stable.getStatus()).isEqualTo(DeploymentStatus.SUCCEEDED);
    stableContainer = stable.getContainerId();
  }

  @Test
  void healthyCanaryIsPromotedStageByStage() {
    CanaryRollout rollout = start("{\"stages\":[50,100],\"observationSeconds\":10}");

    CanaryRollout done = stepUntil(rollout.getId(), r -> !r.getStatus().isActive(), 40);

    assertThat(done.getStatus()).isEqualTo(RolloutStatus.SUCCEEDED);
    Deployment canary = deployments.findById(done.getCanaryDeploymentId()).orElseThrow();
    assertThat(canary.getStatus()).isEqualTo(DeploymentStatus.SUCCEEDED);
    assertThat(canary.isActive()).isTrue();
    assertThat(deployments.findById(done.getStableDeploymentId()).orElseThrow().isActive())
        .isFalse();
    verify(runtime).remove(stableContainer);

    MvcTestResult details = api.get(owner, "/api/v1/canary-rollouts/" + done.getId());
    assertThat(details).hasStatusOk();
    assertThat(details).bodyJson().extractingPath("$.stages[0].decision").isEqualTo("PROMOTED");
    assertThat(details).bodyJson().extractingPath("$.stages[1].decision").isEqualTo("COMPLETED");
    assertThat(details)
        .bodyJson()
        .extractingPath("$.stages[0].metrics.canaryRequests")
        .isEqualTo(200.0);
  }

  @Test
  void faultyCanaryIsAbortedAndStableKeepsServing() {
    canaryErrors = 60; // 30 % of 200 requests fail
    CanaryRollout rollout =
        start(
            "{\"stages\":[10,50,100],\"observationSeconds\":10,"
                + "\"extraVariables\":{\"FAIL_RATE\":\"0.3\"}}");

    CanaryRollout done = stepUntil(rollout.getId(), r -> !r.getStatus().isActive(), 20);

    assertThat(done.getStatus()).isEqualTo(RolloutStatus.FAILED);
    assertThat(done.getFailureReason()).contains("Error rate 30.0%");
    Deployment canary = deployments.findById(done.getCanaryDeploymentId()).orElseThrow();
    assertThat(canary.isActive()).isFalse();
    assertThat(deployments.findById(done.getStableDeploymentId()).orElseThrow().isActive())
        .isTrue();
    verify(runtime).remove(canary.getContainerId());
    // The faulty setting reached only the canary.
    verify(runtime).run(argThat(spec -> "0.3".equals(spec.environment().get("FAIL_RATE"))));
  }

  @Test
  void lowTrafficPausesForAPerson() {
    canaryRequests = 3;
    CanaryRollout rollout = start("{\"stages\":[10,100],\"observationSeconds\":10}");

    CanaryRollout paused =
        stepUntil(rollout.getId(), r -> r.getStatus() == RolloutStatus.PAUSED, 30);
    assertThat(paused.getFailureReason()).startsWith("Not enough traffic to decide");

    MvcTestResult rolledBack =
        api.post(owner, "/api/v1/canary-rollouts/" + rollout.getId() + "/rollback", "{}");
    assertThat(rolledBack).hasStatusOk();
    assertThat(rolledBack).bodyJson().extractingPath("$.status").isEqualTo("ROLLED_BACK");
  }

  @Test
  void prometheusOutagePausesInsteadOfPromoting() {
    doThrow(new PrometheusUnavailableException("timeout")).when(prometheus).instant(anyString());
    CanaryRollout rollout = start("{\"stages\":[10,100],\"observationSeconds\":10}");

    CanaryRollout paused =
        stepUntil(rollout.getId(), r -> r.getStatus() == RolloutStatus.PAUSED, 15);
    assertThat(api.get(owner, "/api/v1/canary-rollouts/" + paused.getId()))
        .bodyJson()
        .extractingPath("$.stages[0].decisionReason")
        .asString()
        .contains("metrics unavailable");
  }

  @Test
  void routingFailureAbortsTheRollout() {
    when(router.appliedWeights(anyString())).thenReturn(Optional.empty());
    CanaryRollout rollout = start("{\"stages\":[10,100],\"observationSeconds\":10}");

    CanaryRollout done = stepUntil(rollout.getId(), r -> !r.getStatus().isActive(), 15);
    assertThat(done.getStatus()).isEqualTo(RolloutStatus.FAILED);
    assertThat(done.getFailureReason()).startsWith("Routing update failed");
  }

  @Test
  void validatesTheRequestAndOneRolloutAtATime() {
    String uri = "/api/v1/environments/" + envId + "/canary-rollouts";
    assertThat(api.post(owner, uri, "{\"stages\":[50,20]}")).hasStatus4xxClientError();
    assertThat(api.post(owner, uri, "{\"extraVariables\":{\"CLOUDFLOW_X\":\"1\"}}"))
        .hasStatus4xxClientError();
    start("{\"stages\":[10,100],\"observationSeconds\":10}");
    assertThat(api.post(owner, uri, "{}")).hasStatus(HttpStatus.CONFLICT);
  }

  private CanaryRollout start(String body) {
    MvcTestResult started =
        api.post(owner, "/api/v1/environments/" + envId + "/canary-rollouts", body);
    assertThat(started).hasStatus2xxSuccessful();
    UUID id = UUID.fromString(read(started, "$.id"));
    CanaryRollout rollout = rollouts.findById(id).orElseThrow();
    // Wait for the canary deployment to be built and running next to stable.
    awaitDeployment(
        rollout.getCanaryDeploymentId().toString(),
        d -> d.getStatus() == DeploymentStatus.CANARY || !d.getStatus().isInProgress());
    return rollout;
  }

  private Optional<CanaryRollout> active() {
    return rollouts.findFirstByEnvironmentIdAndStatusIn(
        UUID.fromString(envId), RolloutStatus.ACTIVE);
  }

  private CanaryRollout stepUntil(UUID id, Predicate<CanaryRollout> done, int seconds) {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(seconds));
    CanaryRollout rollout = rollouts.findById(id).orElseThrow();
    while (Instant.now().isBefore(deadline)) {
      stepper.step(id);
      rollout = rollouts.findById(id).orElseThrow();
      if (done.test(rollout)) {
        return rollout;
      }
      sleep(250);
    }
    throw new AssertionError("Rollout stayed " + rollout.getStatus());
  }

  private Deployment awaitDeployment(String id, Predicate<Deployment> condition) {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
    while (Instant.now().isBefore(deadline)) {
      Deployment deployment = deployments.findById(UUID.fromString(id)).orElseThrow();
      if (condition.test(deployment)) {
        return deployment;
      }
      sleep(25);
    }
    throw new AssertionError("Deployment " + id + " did not reach the expected state");
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
