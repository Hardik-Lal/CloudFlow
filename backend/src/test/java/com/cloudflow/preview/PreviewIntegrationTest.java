package com.cloudflow.preview;

import static com.cloudflow.support.TestApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cloudflow.deployment.engine.ContainerRuntime;
import com.cloudflow.deployment.engine.ContainerSpec;
import com.cloudflow.deployment.engine.ContainerState;
import com.cloudflow.deployment.engine.HealthChecker;
import com.cloudflow.deployment.engine.HealthProbe;
import com.cloudflow.deployment.engine.RunningContainer;
import com.cloudflow.github.client.GithubClient;
import com.cloudflow.github.client.GithubModels.Account;
import com.cloudflow.github.client.GithubModels.PullRequest;
import com.cloudflow.github.client.GithubModels.PullRequestRef;
import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import com.cloudflow.preview.repository.PreviewEnvironmentRepository;
import com.cloudflow.preview.service.PreviewJanitor;
import com.cloudflow.support.IntegrationTest;
import com.cloudflow.support.TestApi;
import com.cloudflow.support.TestProjects;
import com.cloudflow.support.TestProjects.TestProject;
import com.cloudflow.support.TestUsers;
import com.cloudflow.support.TestUsers.TestUser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class PreviewIntegrationTest {

  private static final String WEBHOOK_SECRET = "test-webhook-secret";
  private static final String SECRET = "never-in-a-preview";
  private static final String PR_SHA = "1111111aaaaaaabbbbbbbcccccccdddddddeeeee";
  private static final String PR_SHA_2 = "2222222aaaaaaabbbbbbbcccccccdddddddeeeee";

  @Autowired private TestApi api;
  @Autowired private TestUsers users;
  @Autowired private TestProjects projects;
  @Autowired private MockMvcTester mvc;
  @Autowired private ContainerRuntime runtime;
  @Autowired private HealthChecker healthChecker;
  @Autowired private GithubClient github;
  @Autowired private PreviewEnvironmentRepository previews;
  @Autowired private PreviewJanitor janitor;
  @Autowired private JdbcTemplate jdbc;

  private final AtomicInteger containers = new AtomicInteger();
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
    MvcTestResult created =
        api.post(
            owner,
            "/api/v1/projects/" + project.id() + "/environments",
            "{\"type\":\"DEVELOPMENT\"}");
    String devEnvId = read(created, "$.id");
    api.put(
        owner,
        "/api/v1/environments/" + devEnvId + "/variables/DB_PASSWORD",
        "{\"value\":\"" + SECRET + "\",\"secret\":true}");
    api.put(
        owner,
        "/api/v1/environments/" + devEnvId + "/variables/GREETING",
        "{\"value\":\"hello\",\"secret\":false}");

    when(runtime.build(any(Path.class), any(Path.class), anyString(), any()))
        .thenReturn("sha256:" + "b".repeat(64));
    when(runtime.run(any(ContainerSpec.class)))
        .thenAnswer(
            invocation -> {
              ContainerSpec spec = invocation.getArgument(0);
              return new RunningContainer(
                  "preview-container-" + containers.incrementAndGet(), spec.name(), 33000);
            });
    when(runtime.inspect(anyString()))
        .thenReturn(new ContainerState(true, true, "running", null, 0, Instant.now()));
    when(runtime.imageExists(anyString())).thenReturn(true);
    when(runtime.tailLogs(anyString(), anyInt())).thenReturn(List.of());
    when(healthChecker.probe(any())).thenReturn(new HealthProbe(true, 200, 5, null));
  }

  @Test
  void pullRequestLifecycleFromWebhooks() throws Exception {
    String opened = payload("opened", 7, PR_SHA);
    assertThat(webhook(opened, sign(opened), "delivery-" + UUID.randomUUID()))
        .hasStatus2xxSuccessful();

    PreviewEnvironment ready = await(7, p -> p.getStatus() == PreviewStatus.READY);
    assertThat(ready.getDeployedCommitSha()).isEqualTo(PR_SHA);
    assertThat(ready.getImageTag()).contains(":pr-7-1111111");
    assertThat(ready.getPreviewUrl()).startsWith("http://pr-7-").endsWith(".localhost:8088");
    assertThat(ready.getDirectUrl()).endsWith(":33000");
    verify(runtime)
        .run(
            argThat(
                spec ->
                    "cloudflow-previews".equals(spec.network())
                        && "hello".equals(spec.environment().get("GREETING"))
                        && !spec.environment().containsKey("DB_PASSWORD")
                        && !spec.environment().containsValue(SECRET)
                        && "preview".equals(spec.environment().get("CLOUDFLOW_ENVIRONMENT"))
                        && "7".equals(spec.environment().get("CLOUDFLOW_PREVIEW_PR"))));

    // A new commit rebuilds the exact new head; the old container is retired.
    String synchronize = payload("synchronize", 7, PR_SHA_2);
    String delivery = "delivery-" + UUID.randomUUID();
    assertThat(webhook(synchronize, sign(synchronize), delivery)).hasStatus2xxSuccessful();
    // GitHub redelivers: the same delivery id is ignored.
    assertThat(webhook(synchronize, sign(synchronize), delivery)).hasStatus2xxSuccessful();
    PreviewEnvironment updated = await(7, p -> PR_SHA_2.equals(p.getDeployedCommitSha()));
    assertThat(updated.getStatus()).isEqualTo(PreviewStatus.READY);
    verify(runtime, times(2)).run(any(ContainerSpec.class));
    verify(runtime).remove("preview-container-1");

    MvcTestResult listed = api.get(owner, "/api/v1/projects/" + project.id() + "/previews");
    assertThat(listed).hasStatusOk();
    assertThat(listed).bodyJson().extractingPath("$[0].pullRequestNumber").isEqualTo(7);
    assertThat(listed).bodyJson().extractingPath("$[0].status").isEqualTo("READY");

    // Closing the pull request removes the preview and its resources.
    clearInvocations(runtime);
    String closed = payload("closed", 7, PR_SHA_2);
    assertThat(webhook(closed, sign(closed), "delivery-" + UUID.randomUUID()))
        .hasStatus2xxSuccessful();
    PreviewEnvironment deleted = await(7, p -> p.getStatus() == PreviewStatus.DELETED);
    assertThat(deleted.getDeletedAt()).isNotNull();
    verify(runtime, atLeastOnce()).remove("preview-container-2");
    verify(runtime).removeVolume("cf-preview-" + deleted.getId());
  }

  @Test
  void rejectsUnsignedWebhooks() {
    String opened = payload("opened", 8, PR_SHA);
    assertThat(webhook(opened, "sha256=" + "0".repeat(64), "d-" + UUID.randomUUID()))
        .hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(
            previews.findAllByProjectIdOrderByPullRequestNumberDesc(UUID.fromString(project.id())))
        .isEmpty();
  }

  @Test
  void manualPreviewNeedsAnOpenPullRequestAndPermission() {
    when(github.listPullRequests(anyString(), eq("octo"), eq(project.repositoryName()), eq("open")))
        .thenReturn(
            List.of(
                new PullRequest(
                    12,
                    "Add feature",
                    "open",
                    false,
                    "https://github.com/octo/" + project.repositoryName() + "/pull/12",
                    new Account("dev", null),
                    new PullRequestRef("feature", PR_SHA),
                    new PullRequestRef("main", "0".repeat(40)),
                    Instant.now(),
                    Instant.now())));
    String uri = "/api/v1/projects/" + project.id() + "/previews";

    assertThat(api.post(owner, uri, "{\"pullRequestNumber\":99}")).hasStatus4xxClientError();
    TestUser viewer = api.addMember(owner, orgId, "VIEWER");
    assertThat(api.post(viewer, uri, "{\"pullRequestNumber\":12}")).hasStatus(HttpStatus.FORBIDDEN);

    MvcTestResult created = api.post(owner, uri, "{\"pullRequestNumber\":12}");
    assertThat(created).hasStatus2xxSuccessful();
    assertThat(created).bodyJson().extractingPath("$.triggerSource").isEqualTo("MANUAL");
    assertThat(await(12, p -> p.getStatus() == PreviewStatus.READY).getDeployedCommitSha())
        .isEqualTo(PR_SHA);
  }

  @Test
  void expiredPreviewsAreCleanedUpByTheJanitor() throws Exception {
    String opened = payload("opened", 21, PR_SHA);
    webhook(opened, sign(opened), "delivery-" + UUID.randomUUID());
    PreviewEnvironment ready = await(21, p -> p.getStatus() == PreviewStatus.READY);

    jdbc.update(
        "update preview_environments set expires_at = now() - interval '1 hour' where id = ?",
        ready.getId());
    janitor.sweep();

    assertThat(await(21, p -> p.getStatus() == PreviewStatus.DELETED).getDeletedAt()).isNotNull();
  }

  private PreviewEnvironment await(int number, Predicate<PreviewEnvironment> condition) {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
    PreviewEnvironment last = null;
    while (Instant.now().isBefore(deadline)) {
      last =
          previews
              .findAllByProjectIdOrderByPullRequestNumberDesc(UUID.fromString(project.id()))
              .stream()
              .filter(p -> p.getPullRequestNumber() == number)
              .findFirst()
              .orElse(null);
      if (last != null && condition.test(last)) {
        return last;
      }
      try {
        Thread.sleep(50);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }
    throw new AssertionError(
        "Preview #"
            + number
            + " did not reach the expected state; last: "
            + (last == null ? "none" : last.getStatus() + " " + last.getErrorSummary()));
  }

  private String payload(String action, int number, String sha) {
    return """
        {"action":"%s","number":%d,
         "pull_request":{"number":%d,"title":"Change %d","state":"%s","merged":false,
           "html_url":"https://github.com/octo/%s/pull/%d","user":{"login":"dev"},
           "head":{"ref":"feature-%d","sha":"%s"},"base":{"ref":"main","sha":"%s"}},
         "repository":{"full_name":"octo/%s"}}
        """
        .formatted(
            action,
            number,
            number,
            number,
            "closed".equals(action) ? "closed" : "open",
            project.repositoryName(),
            number,
            number,
            sha,
            "0".repeat(40),
            project.repositoryName());
  }

  private MvcTestResult webhook(String payload, String signature, String deliveryId) {
    return mvc.post()
        .uri("/api/v1/webhooks/github")
        .header("X-GitHub-Event", "pull_request")
        .header("X-GitHub-Delivery", deliveryId)
        .header("X-Hub-Signature-256", signature)
        .contentType(MediaType.APPLICATION_JSON)
        .content(payload)
        .exchange();
  }

  private static String sign(String payload) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return "sha256="
        + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
  }
}
