package com.cloudflow.agent;

import static com.cloudflow.support.TestApi.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cloudflow.assistant.client.AiModels.AgentPlan;
import com.cloudflow.assistant.client.AiModels.AgentPlanArguments;
import com.cloudflow.assistant.client.AiModels.AgentPlanRequest;
import com.cloudflow.assistant.client.AiServiceClient;
import com.cloudflow.audit.repository.AuditLogRepository;
import com.cloudflow.common.exception.ExternalServiceException;
import com.cloudflow.deployment.domain.Deployment;
import com.cloudflow.deployment.domain.TriggerType;
import com.cloudflow.deployment.repository.DeploymentRepository;
import com.cloudflow.support.IntegrationTest;
import com.cloudflow.support.TestApi;
import com.cloudflow.support.TestProjects;
import com.cloudflow.support.TestUsers;
import com.cloudflow.support.TestUsers.TestUser;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
class AgentIntegrationTest {

  @Autowired private TestApi api;
  @Autowired private TestUsers users;
  @Autowired private TestProjects projects;
  @Autowired private AiServiceClient ai;
  @Autowired private DeploymentRepository deployments;
  @Autowired private AuditLogRepository auditLogs;
  @Autowired private JdbcTemplate jdbc;

  private TestUser owner;
  private String orgId;
  private String projectId;
  private String devEnvId;
  private String prodEnvId;

  @BeforeEach
  void setUp() {
    owner = users.create("owner");
    orgId = api.createOrganization(owner);
    projectId = projects.create(owner, orgId, List.of("app.py", "requirements.txt"));
    devEnvId = createEnvironment("DEVELOPMENT");
    prodEnvId = createEnvironment("PRODUCTION");
    when(ai.enabled()).thenReturn(true);
  }

  @Test
  void readToolsRunImmediatelyAndAreRecorded() {
    plan("get_project_status", null, null);
    String session = session(owner);

    MvcTestResult turn = send(owner, session, "Show unhealthy environments", null);

    assertThat(turn).hasStatusOk();
    assertThat(turn).bodyJson().extractingPath("$.action.tool").isEqualTo("get_project_status");
    assertThat(turn).bodyJson().extractingPath("$.action.mutates").isEqualTo(false);
    assertThat(turn).bodyJson().extractingPath("$.action.status").isEqualTo("SUCCEEDED");
    assertThat(turn).bodyJson().extractingPath("$.action.result.environments").asArray().hasSize(2);
    assertThat(turn).bodyJson().extractingPath("$.plannerMode").isEqualTo("RULES");
    assertThat(read(turn, "$.agentMessage.content")).contains("environment");

    MvcTestResult history = api.get(owner, "/api/v1/agent/sessions/" + session);
    assertThat(history).bodyJson().extractingPath("$.messages").asArray().hasSize(2);
    assertThat(history)
        .bodyJson()
        .extractingPath("$.title")
        .isEqualTo("Show unhealthy environments");
  }

  @Test
  void deploymentsWaitForApprovalAndRunOnce() {
    plan("deploy_project", "DEVELOPMENT", null);
    String session = session(owner);

    MvcTestResult turn = send(owner, session, "Deploy the latest commit to dev", null);
    assertThat(turn).bodyJson().extractingPath("$.action.status").isEqualTo("AWAITING_APPROVAL");
    assertThat(turn).bodyJson().extractingPath("$.action.risk").isEqualTo("MEDIUM");
    assertThat(turn).bodyJson().extractingPath("$.action.canApprove").isEqualTo(true);
    assertThat(read(turn, "$.agentMessage.content")).contains("Approve it to run");
    String actionId = read(turn, "$.action.id");
    // Nothing happened yet: the proposal is only a suggestion.
    assertThat(deploymentsOf(devEnvId)).isZero();

    MvcTestResult approved =
        api.post(owner, "/api/v1/agent/actions/" + actionId + "/approve", "{}");
    assertThat(approved).hasStatusOk();
    assertThat(approved).bodyJson().extractingPath("$.status").isEqualTo("SUCCEEDED");
    assertThat(approved).bodyJson().extractingPath("$.approval.status").isEqualTo("APPROVED");
    assertThat(read(approved, "$.deploymentId")).isNotNull();
    assertThat(deploymentsOf(devEnvId)).isEqualTo(1);

    // A second click (or a replayed request) cannot deploy again.
    assertThat(api.post(owner, "/api/v1/agent/actions/" + actionId + "/approve", "{}"))
        .hasStatus(HttpStatus.CONFLICT);
    assertThat(deploymentsOf(devEnvId)).isEqualTo(1);

    assertThat(auditActions(actionId))
        .contains("AGENT_ACTION_PROPOSED", "AGENT_ACTION_APPROVED", "AGENT_ACTION_EXECUTED");
  }

  @Test
  void productionChangesNeedAnApproverWithProductionPermission() {
    TestUser developer = api.addMember(owner, orgId, "DEVELOPER");
    plan("deploy_project", "PRODUCTION", "abcdef1");
    String session = session(developer);

    MvcTestResult turn = send(developer, session, "Ship abcdef1 to prod", null);
    assertThat(turn).bodyJson().extractingPath("$.action.status").isEqualTo("AWAITING_APPROVAL");
    assertThat(turn).bodyJson().extractingPath("$.action.risk").isEqualTo("HIGH");
    assertThat(turn).bodyJson().extractingPath("$.action.arguments.commitSha").isEqualTo("abcdef1");
    assertThat(turn).bodyJson().extractingPath("$.action.canApprove").isEqualTo(false);
    assertThat(turn)
        .bodyJson()
        .extractingPath("$.action.approval.requiredPermission")
        .isEqualTo("DEPLOYMENT_TRIGGER_PRODUCTION");
    String actionId = read(turn, "$.action.id");

    assertThat(api.post(developer, "/api/v1/agent/actions/" + actionId + "/approve", "{}"))
        .hasStatus(HttpStatus.FORBIDDEN);
    assertThat(deploymentsOf(prodEnvId)).isZero();

    MvcTestResult pending = api.get(owner, "/api/v1/projects/" + projectId + "/agent/approvals");
    assertThat(pending).bodyJson().extractingPath("$[0].id").isEqualTo(actionId);
    assertThat(pending).bodyJson().extractingPath("$[0].canApprove").isEqualTo(true);

    assertThat(api.post(owner, "/api/v1/agent/actions/" + actionId + "/approve", "{}"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.status")
        .isEqualTo("SUCCEEDED");
    assertThat(deploymentsOf(prodEnvId)).isEqualTo(1);
  }

  @Test
  void viewersAreDeniedAndCannotApprove() {
    TestUser viewer = api.addMember(owner, orgId, "VIEWER");
    plan("rollback_deployment", "DEVELOPMENT", null);

    MvcTestResult turn = send(viewer, session(viewer), "Roll back dev", null);
    assertThat(turn).hasStatusOk();
    assertThat(turn).bodyJson().extractingPath("$.action.status").isEqualTo("REJECTED");
    assertThat(read(turn, "$.agentMessage.content")).contains("VIEWER").contains("Roll back");
    assertThat(auditActions(read(turn, "$.action.id"))).contains("AGENT_ACTION_DENIED");

    plan("deploy_project", "DEVELOPMENT", null);
    String ownerSession = session(owner);
    String actionId = read(send(owner, ownerSession, "deploy dev", null), "$.action.id");
    assertThat(api.post(viewer, "/api/v1/agent/actions/" + actionId + "/approve", "{}"))
        .hasStatus(HttpStatus.FORBIDDEN);
    // Sessions are private to their owner.
    assertThat(api.get(viewer, "/api/v1/agent/sessions/" + ownerSession))
        .hasStatus(HttpStatus.NOT_FOUND);
  }

  @Test
  void rollbackReturnsToTheExactDeploymentThatWasApproved() {
    Deployment older = successfulDeployment("1111111111111111111111111111111111111111");
    older.deactivate(false);
    deployments.save(older);
    successfulDeployment("2222222222222222222222222222222222222222");
    plan("rollback_deployment", "DEVELOPMENT", null);

    MvcTestResult turn = send(owner, session(owner), "roll back dev", null);
    assertThat(turn).bodyJson().extractingPath("$.action.risk").isEqualTo("HIGH");
    assertThat(turn)
        .bodyJson()
        .extractingPath("$.action.arguments.targetDeploymentId")
        .isEqualTo(older.getId().toString());
    assertThat(read(turn, "$.agentMessage.content")).contains("1111111");

    MvcTestResult approved =
        api.post(owner, "/api/v1/agent/actions/" + read(turn, "$.action.id") + "/approve", "{}");
    assertThat(approved).bodyJson().extractingPath("$.status").isEqualTo("SUCCEEDED");
    Deployment rollback =
        deployments.findById(UUID.fromString(read(approved, "$.deploymentId"))).orElseThrow();
    assertThat(rollback.getRollbackOfId()).isEqualTo(older.getId());
  }

  @Test
  void impossibleActionsAreExplainedInsteadOfProposed() {
    plan("restart_service", "DEVELOPMENT", null);
    MvcTestResult turn = send(owner, session(owner), "restart dev", null);
    assertThat(read(turn, "$.agentMessage.content"))
        .isEqualTo("Nothing is running in Development.");
    assertThat(turn).bodyJson().extractingPath("$.action").isNull();
  }

  @Test
  void theModelCannotPickUnknownToolsOrForeignEnvironments() {
    plan("drop_database", null, null);
    MvcTestResult unknown = send(owner, session(owner), "drop the database", null);
    assertThat(unknown).bodyJson().extractingPath("$.action").isNull();

    // An environment id from elsewhere is ignored, so the agent asks which environment.
    plan("deploy_project", null, null);
    MvcTestResult foreign = send(owner, session(owner), "deploy", UUID.randomUUID().toString());
    assertThat(foreign).bodyJson().extractingPath("$.action").isNull();
    assertThat(read(foreign, "$.agentMessage.content"))
        .startsWith("Which environment?")
        .contains("Development", "Production");

    plan("deploy_project", "STAGING", null);
    assertThat(read(send(owner, session(owner), "deploy staging", null), "$.agentMessage.content"))
        .isEqualTo("This project has no Staging environment.");
  }

  @Test
  void aRetriedMessageIsAnsweredOnce() {
    plan("deploy_project", "DEVELOPMENT", null);
    String session = session(owner);
    String clientId = UUID.randomUUID().toString();
    String body = "{\"content\":\"deploy dev\",\"clientMessageId\":\"" + clientId + "\"}";

    MvcTestResult first = api.post(owner, "/api/v1/agent/sessions/" + session + "/messages", body);
    MvcTestResult second = api.post(owner, "/api/v1/agent/sessions/" + session + "/messages", body);

    assertThat(read(second, "$.action.id")).isEqualTo(read(first, "$.action.id"));
    verify(ai, times(1)).planAgent(any());
    // Asking again in other words reuses the pending proposal rather than adding another.
    MvcTestResult again = send(owner, session, "deploy to development please", null);
    assertThat(read(again, "$.action.id")).isEqualTo(read(first, "$.action.id"));
  }

  @Test
  void expiredApprovalsCannotBeApproved() {
    plan("deploy_project", "DEVELOPMENT", null);
    String actionId = read(send(owner, session(owner), "deploy dev", null), "$.action.id");
    jdbc.update(
        "update agent_action_approvals set expires_at = now() - interval '1 minute'"
            + " where action_id = ?::uuid",
        actionId);

    assertThat(api.post(owner, "/api/v1/agent/actions/" + actionId + "/approve", "{}"))
        .hasStatus(HttpStatus.CONFLICT);
    assertThat(api.get(owner, "/api/v1/agent/actions/" + actionId))
        .bodyJson()
        .extractingPath("$.status")
        .isEqualTo("EXPIRED");
    assertThat(deploymentsOf(devEnvId)).isZero();
  }

  @Test
  void pastedSecretsAreRedactedBeforeStorageAndTheModel() {
    plan(null, null, null);
    String session = session(owner);

    MvcTestResult turn =
        send(
            owner,
            session,
            "my token is ghp_abcdefghijklmnopqrstuvwxyz123456, password=hunter2!",
            null);

    assertThat(read(turn, "$.userMessage.content"))
        .doesNotContain("ghp_abcdefghijklmnopqrstuvwxyz123456")
        .doesNotContain("hunter2")
        .contains("[redacted]");
    ArgumentCaptor<AgentPlanRequest> sent = ArgumentCaptor.forClass(AgentPlanRequest.class);
    verify(ai).planAgent(sent.capture());
    assertThat(sent.getValue().message()).doesNotContain("hunter2").doesNotContain("ghp_abc");
  }

  @Test
  void anUnavailableAiServiceIsReportedWithoutActing() {
    when(ai.planAgent(any())).thenThrow(new ExternalServiceException("AI service", "down"));

    MvcTestResult turn = send(owner, session(owner), "deploy dev", null);

    assertThat(turn).hasStatusOk();
    assertThat(turn).bodyJson().extractingPath("$.plannerMode").isEqualTo("NONE");
    assertThat(read(turn, "$.agentMessage.content")).contains("unavailable");
    assertThat(deploymentsOf(devEnvId)).isZero();
  }

  @Test
  void scalingIsExplainedWhenTheEnvironmentCannotAutoscale() {
    when(ai.planAgent(any()))
        .thenReturn(
            new AgentPlan(
                "I can set autoscaling.",
                "scale_service",
                new AgentPlanArguments("DEVELOPMENT", null, 2, 4),
                "RULES"));
    MvcTestResult turn = send(owner, session(owner), "scale dev between 2 and 4", null);

    assertThat(turn).hasStatusOk();
    assertThat(read(turn, "$.agentMessage.content")).contains("Kubernetes deployment target");
    assertThat(turn).bodyJson().extractingPath("$.action").isNull();
  }

  // ---------------------------------------------------------------- helpers

  private void plan(String tool, String environment, String commitSha) {
    when(ai.planAgent(any()))
        .thenReturn(
            new AgentPlan(
                "Proposed by the planner.",
                tool,
                new AgentPlanArguments(environment, commitSha, null, null),
                "RULES"));
  }

  private String session(TestUser user) {
    MvcTestResult created =
        api.post(user, "/api/v1/projects/" + projectId + "/agent/sessions", "{}");
    assertThat(created).hasStatus(HttpStatus.CREATED);
    return read(created, "$.id");
  }

  private MvcTestResult send(TestUser user, String session, String content, String environmentId) {
    String body =
        "{\"content\":\""
            + content
            + "\""
            + (environmentId == null ? "" : ",\"environmentId\":\"" + environmentId + "\"")
            + "}";
    return api.post(user, "/api/v1/agent/sessions/" + session + "/messages", body);
  }

  private String createEnvironment(String type) {
    MvcTestResult created =
        api.post(
            owner,
            "/api/v1/projects/" + projectId + "/environments",
            "{\"type\":\"" + type + "\"}");
    assertThat(created).hasStatus(HttpStatus.CREATED);
    return read(created, "$.id");
  }

  private long deploymentsOf(String environmentId) {
    return deployments.findAll().stream()
        .filter(d -> d.getEnvironmentId().toString().equals(environmentId))
        .count();
  }

  private List<String> auditActions(String actionId) {
    return auditLogs.findAll().stream()
        .filter(log -> actionId.equals(log.getResourceId()))
        .map(log -> log.getAction().name())
        .toList();
  }

  private Deployment successfulDeployment(String sha) {
    Deployment deployment =
        Deployment.build(
            UUID.fromString(projectId),
            UUID.fromString(devEnvId),
            owner.id(),
            TriggerType.MANUAL,
            "main",
            sha);
    deployment.start(Instant.now());
    deployment.recordImage("localhost:5000/app:" + sha.substring(0, 7), "sha256:" + sha);
    deployment.succeed(Instant.now());
    return deployments.save(deployment);
  }
}
