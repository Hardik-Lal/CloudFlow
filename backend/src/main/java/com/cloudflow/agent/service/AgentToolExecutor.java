package com.cloudflow.agent.service;

import com.cloudflow.agent.domain.AgentAction;
import com.cloudflow.agent.domain.AgentTool;
import com.cloudflow.assistant.client.AiModels.Answer;
import com.cloudflow.assistant.client.AiServiceClient;
import com.cloudflow.assistant.service.AssistantService;
import com.cloudflow.autoscaling.dto.AutoscalingResponse;
import com.cloudflow.autoscaling.dto.UpdateAutoscalingRequest;
import com.cloudflow.autoscaling.service.AutoscalingService;
import com.cloudflow.common.exception.ExternalServiceException;
import com.cloudflow.deployment.domain.DeploymentStatus;
import com.cloudflow.deployment.dto.ActiveDeployment;
import com.cloudflow.deployment.dto.DeploymentLogResponse;
import com.cloudflow.deployment.dto.DeploymentResponse;
import com.cloudflow.deployment.engine.EnvironmentSecretMasker;
import com.cloudflow.deployment.engine.SecretMasker;
import com.cloudflow.deployment.service.DeploymentQueryService;
import com.cloudflow.deployment.service.DeploymentService;
import com.cloudflow.environment.dto.EnvironmentResponse;
import com.cloudflow.environment.service.EnvironmentService;
import com.cloudflow.monitoring.dto.EnvironmentMetricsResponse;
import com.cloudflow.monitoring.dto.HealthSummary;
import com.cloudflow.monitoring.dto.MetricSample;
import com.cloudflow.monitoring.dto.ServiceStatus;
import com.cloudflow.monitoring.service.MonitoringService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

/**
 * Runs the allowlisted agent tools by calling the platform's existing services as the acting user,
 * so the same permission checks, validation and audit records apply as for a click in the UI.
 * Nothing here builds shell commands or Kubernetes manifests.
 */
@Component
public class AgentToolExecutor {

  static final int LOG_LINES = 40;
  static final int FAILURE_LINES = 12;
  static final int RECENT_DEPLOYMENTS = 20;

  /** Argument keys stored on an action. */
  static final String ARG_COMMIT = "commitSha";

  static final String ARG_MIN_REPLICAS = "minReplicas";
  static final String ARG_MAX_REPLICAS = "maxReplicas";
  static final String ARG_CPU_TARGET = "cpuTargetPercent";
  static final int MAX_AGENT_REPLICAS = 10;

  static final String ARG_TARGET_DEPLOYMENT = "targetDeploymentId";
  static final String ARG_FROM_DEPLOYMENT = "fromDeploymentId";

  private final EnvironmentService environments;
  private final DeploymentService deployments;
  private final DeploymentQueryService deploymentQueries;
  private final MonitoringService monitoring;
  private final EnvironmentSecretMasker secretMasker;
  private final AssistantService assistant;
  private final AiServiceClient ai;

  private final AutoscalingService autoscaling;

  public AgentToolExecutor(
      EnvironmentService environments,
      DeploymentService deployments,
      DeploymentQueryService deploymentQueries,
      MonitoringService monitoring,
      EnvironmentSecretMasker secretMasker,
      AssistantService assistant,
      AiServiceClient ai,
      AutoscalingService autoscaling) {
    this.autoscaling = autoscaling;
    this.environments = environments;
    this.deployments = deployments;
    this.deploymentQueries = deploymentQueries;
    this.monitoring = monitoring;
    this.secretMasker = secretMasker;
    this.assistant = assistant;
    this.ai = ai;
  }

  /**
   * Fixes exactly what a mutating tool will do, before anyone approves it: the commit a restart
   * redeploys, the deployment a rollback returns to. What is approved is what runs.
   *
   * @throws ToolFailure if the action is impossible now (nothing running, nothing to roll back to)
   */
  public Map<String, String> prepare(
      AgentTool tool,
      EnvironmentResponse environment,
      String commitSha,
      Integer minReplicas,
      Integer maxReplicas,
      UUID userId) {
    Map<String, String> arguments = new LinkedHashMap<>();
    switch (tool) {
      case DEPLOY_PROJECT -> {
        if (commitSha != null) {
          arguments.put(ARG_COMMIT, commitSha);
        }
      }
      case RESTART_SERVICE -> {
        DeploymentResponse running = running(environment, userId);
        if (running.commitSha() == null) {
          throw new ToolFailure("The running deployment has no recorded commit to redeploy.");
        }
        arguments.put(ARG_FROM_DEPLOYMENT, running.id().toString());
        arguments.put(ARG_COMMIT, running.commitSha());
      }
      case ROLLBACK_DEPLOYMENT -> {
        DeploymentResponse running = running(environment, userId);
        var previous =
            deploymentQueries
                .previousSuccessful(environment.id(), running.createdAt())
                .orElseThrow(
                    () ->
                        new ToolFailure(
                            "There is no earlier successful deployment of "
                                + label(environment)
                                + " to roll back to."));
        arguments.put(ARG_FROM_DEPLOYMENT, running.id().toString());
        arguments.put(ARG_TARGET_DEPLOYMENT, previous.getId().toString());
        if (previous.getCommitSha() != null) {
          arguments.put(ARG_COMMIT, previous.getCommitSha());
        }
      }
      case SCALE_SERVICE -> {
        autoscaling
            .unavailableReason(environment.id())
            .ifPresent(
                reason -> {
                  throw new ToolFailure(reason + ".");
                });
        if (minReplicas == null && maxReplicas == null) {
          throw new ToolFailure(
              "Say how many replicas, for example \"scale staging between 2 and 4 replicas\".");
        }
        int min = minReplicas != null ? minReplicas : maxReplicas;
        int max = maxReplicas != null ? maxReplicas : min;
        if (min < 1 || max > MAX_AGENT_REPLICAS || min > max) {
          throw new ToolFailure(
              "Replicas must be between 1 and "
                  + MAX_AGENT_REPLICAS
                  + ", with the minimum not above the maximum.");
        }
        Integer currentTarget = autoscaling.get(environment.id(), userId).cpuTargetPercent();
        arguments.put(ARG_MIN_REPLICAS, String.valueOf(min));
        arguments.put(ARG_MAX_REPLICAS, String.valueOf(max));
        arguments.put(ARG_CPU_TARGET, String.valueOf(currentTarget != null ? currentTarget : 70));
      }
      default -> {
        // Read tools take no extra arguments.
      }
    }
    return arguments;
  }

  /** Runs the tool. Permission failures and conflicts propagate to the caller. */
  public ToolResult execute(AgentAction action, UUID userId) {
    return switch (action.getToolName()) {
      case GET_PROJECT_STATUS ->
          projectStatus(action.getProjectId(), action.getEnvironmentId(), userId);
      case GET_RESOURCE_METRICS -> resourceMetrics(action.getEnvironmentId(), userId);
      case GET_DEPLOYMENT_LOGS -> logs(action, userId);
      case EXPLAIN_DEPLOYMENT_FAILURE -> explainFailure(action, userId);
      case DEPLOY_PROJECT -> deploy(action, userId);
      case RESTART_SERVICE -> restart(action, userId);
      case ROLLBACK_DEPLOYMENT -> rollback(action, userId);
      case SCALE_SERVICE -> scale(action, userId);
    };
  }

  private ToolResult projectStatus(UUID projectId, UUID environmentId, UUID userId) {
    List<Map<String, Object>> rows = new ArrayList<>();
    List<String> problems = new ArrayList<>();
    for (EnvironmentResponse environment : environments.list(projectId, userId)) {
      if (environmentId != null && !environment.id().equals(environmentId)) {
        continue;
      }
      EnvironmentMetricsResponse metrics = monitoring.metrics(environment.id(), userId);
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("environment", label(environment));
      row.put("branch", environment.branch());
      row.put("status", metrics.status().name());
      putHealth(row, metrics.health());
      latest(environment.id(), userId)
          .ifPresent(
              deployment -> {
                row.put("latestDeployment", deployment.status().name());
                putIfPresent(row, "commit", shortSha(deployment.commitSha()));
                putIfPresent(row, "url", deployment.url());
              });
      rows.add(row);
      if (metrics.status() == ServiceStatus.DOWN || metrics.status() == ServiceStatus.DEGRADED) {
        problems.add(
            label(environment) + " is " + metrics.status().name().toLowerCase(Locale.ROOT));
      }
    }
    if (rows.isEmpty()) {
      return ToolResult.of("This project has no environments yet.", Map.of("environments", rows));
    }
    long up = rows.stream().filter(row -> "UP".equals(row.get("status"))).count();
    String summary =
        problems.isEmpty()
            ? up + " of " + rows.size() + " environment(s) are up and healthy; none are failing."
            : "Needs attention: " + String.join("; ", problems) + ".";
    return ToolResult.of(summary, Map.of("environments", rows));
  }

  private ToolResult resourceMetrics(UUID environmentId, UUID userId) {
    EnvironmentMetricsResponse metrics = monitoring.metrics(environmentId, userId);
    EnvironmentResponse environment = environments.get(environmentId, userId);
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("environment", label(environment));
    data.put("status", metrics.status().name());
    MetricSample current = metrics.current();
    if (current == null) {
      return ToolResult.of(
          label(environment) + " has no metrics yet (status " + metrics.status().name() + ").",
          data);
    }
    data.put("cpuPercent", round(current.cpuPercent()));
    data.put("memoryMb", current.memoryBytes() / (1024 * 1024));
    if (current.memoryLimitBytes() > 0) {
      data.put("memoryLimitMb", current.memoryLimitBytes() / (1024 * 1024));
    }
    data.put("uptimeSeconds", current.uptimeSeconds());
    data.put("restarts", current.restartCount());
    putIfPresent(data, "responseTimeMs", current.responseTimeMs());
    putHealth(data, metrics.health());
    String summary =
        label(environment)
            + " is "
            + metrics.status().name()
            + ": CPU "
            + round(current.cpuPercent())
            + "%, memory "
            + data.get("memoryMb")
            + " MB"
            + (data.containsKey("memoryLimitMb") ? " of " + data.get("memoryLimitMb") + " MB" : "")
            + (data.containsKey("uptimePercent")
                ? ", " + data.get("uptimePercent") + "% of health checks passing"
                : "")
            + ".";
    return ToolResult.of(summary, data);
  }

  private ToolResult logs(AgentAction action, UUID userId) {
    DeploymentResponse deployment =
        latestIn(action, userId, null)
            .orElseThrow(() -> new ToolFailure("There are no deployments yet, so no logs."));
    List<String> lines = maskedLines(deployment, userId, false);
    List<String> tail = lines.subList(Math.max(0, lines.size() - LOG_LINES), lines.size());
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("deploymentId", deployment.id().toString());
    data.put("status", deployment.status().name());
    data.put("lines", tail);
    return ToolResult.of(
        "The last "
            + tail.size()
            + " log lines of deployment "
            + shortId(deployment.id())
            + " ("
            + deployment.status().name()
            + ").",
        data);
  }

  private ToolResult explainFailure(AgentAction action, UUID userId) {
    DeploymentResponse failed =
        latestIn(action, userId, DeploymentStatus.FAILED)
            .orElseThrow(
                () -> new ToolFailure("No failed deployment found among the recent deployments."));
    List<String> important =
        maskedLines(failed, userId, true).stream().limit(FAILURE_LINES).toList();
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("deploymentId", failed.id().toString());
    putIfPresent(data, "failureReason", failed.failureReason());
    putIfPresent(data, "commit", shortSha(failed.commitSha()));
    data.put("evidence", important);
    String summary =
        "Deployment "
            + shortId(failed.id())
            + " failed"
            + (failed.failureReason() != null ? ": " + failed.failureReason() : "")
            + ".";
    Optional<Answer> analysis = analyze(failed.id(), userId);
    if (analysis.isPresent()) {
      Answer answer = analysis.get();
      data.put("analysis", answer.answer());
      putIfPresent(data, "likelyCause", answer.likelyCause());
      data.put("recommendedActions", answer.recommendedActions());
      data.put("confidence", answer.confidence());
      summary += " " + answer.answer();
    } else {
      data.put("analysis", "Rule-based summary (AI analysis is not configured).");
    }
    return ToolResult.of(summary, data);
  }

  private ToolResult deploy(AgentAction action, UUID userId) {
    String commit = action.getArguments().get(ARG_COMMIT);
    DeploymentResponse deployment = deployments.trigger(action.getEnvironmentId(), userId, commit);
    return queued(
        "Deployment "
            + shortId(deployment.id())
            + " queued for "
            + where(action)
            + " ("
            + (commit != null
                ? "commit " + shortSha(commit)
                : "latest commit of " + deployment.branch())
            + ").",
        deployment);
  }

  private ToolResult restart(AgentAction action, UUID userId) {
    String commit = action.getArguments().get(ARG_COMMIT);
    DeploymentResponse deployment = deployments.trigger(action.getEnvironmentId(), userId, commit);
    return queued(
        "Restarting "
            + where(action)
            + ": deployment "
            + shortId(deployment.id())
            + " redeploys commit "
            + shortSha(commit)
            + ".",
        deployment);
  }

  private ToolResult rollback(AgentAction action, UUID userId) {
    UUID target = UUID.fromString(action.getArguments().get(ARG_TARGET_DEPLOYMENT));
    DeploymentResponse deployment = deployments.rollback(target, userId);
    return queued(
        "Rolling back "
            + where(action)
            + " to deployment "
            + shortId(target)
            + ": deployment "
            + shortId(deployment.id())
            + " queued.",
        deployment);
  }

  private ToolResult scale(AgentAction action, UUID userId) {
    int min = Integer.parseInt(action.getArguments().get(ARG_MIN_REPLICAS));
    int max = Integer.parseInt(action.getArguments().get(ARG_MAX_REPLICAS));
    int cpu = Integer.parseInt(action.getArguments().get(ARG_CPU_TARGET));
    AutoscalingResponse result =
        autoscaling.update(
            action.getEnvironmentId(), userId, new UpdateAutoscalingRequest(min, max, cpu, null));
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("minReplicas", min);
    data.put("maxReplicas", max);
    data.put("cpuTargetPercent", cpu);
    data.put("syncStatus", String.valueOf(result.syncStatus()));
    putIfPresent(data, "note", result.lastError());
    return ToolResult.of(
        "Autoscaling of "
            + where(action)
            + " set to "
            + (min == max ? min + " replica(s)" : min + "–" + max + " replicas")
            + " at "
            + cpu
            + "% CPU ("
            + result.syncStatus()
            + ").",
        data);
  }

  private static ToolResult queued(String summary, DeploymentResponse deployment) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("deploymentId", deployment.id().toString());
    data.put("status", deployment.status().name());
    putIfPresent(data, "commit", shortSha(deployment.commitSha()));
    return new ToolResult(summary, data, deployment.id());
  }

  private DeploymentResponse running(EnvironmentResponse environment, UUID userId) {
    ActiveDeployment active =
        deploymentQueries
            .activeFor(environment.id())
            .orElseThrow(
                () -> new ToolFailure("Nothing is running in " + label(environment) + "."));
    return deployments.get(active.deploymentId(), userId);
  }

  private Optional<DeploymentResponse> latest(UUID environmentId, UUID userId) {
    return deployments.listForEnvironment(environmentId, userId, recent(1)).content().stream()
        .findFirst();
  }

  /**
   * The newest deployment (with {@code status}, if given) in the action's environment or project.
   */
  private Optional<DeploymentResponse> latestIn(
      AgentAction action, UUID userId, DeploymentStatus status) {
    List<DeploymentResponse> recent =
        action.getEnvironmentId() != null
            ? deployments
                .listForEnvironment(action.getEnvironmentId(), userId, recent(RECENT_DEPLOYMENTS))
                .content()
            : deployments
                .listForProject(action.getProjectId(), userId, recent(RECENT_DEPLOYMENTS))
                .content();
    return recent.stream().filter(d -> status == null || d.status() == status).findFirst();
  }

  /** Log lines with environment secrets and credential-looking values masked. */
  private List<String> maskedLines(
      DeploymentResponse deployment, UUID userId, boolean warningsAndErrorsOnly) {
    SecretMasker masker = secretMasker.forEnvironment(deployment.environmentId());
    return deployments.logs(deployment.id(), userId, 0, 1000).stream()
        .filter(line -> !warningsAndErrorsOnly || !"INFO".equals(line.level().name()))
        .map(AgentToolExecutor::format)
        .map(masker::mask)
        .map(AgentRedactor::redact)
        .toList();
  }

  private static String format(DeploymentLogResponse line) {
    return "[" + line.phase() + "] " + line.level() + " " + line.message();
  }

  private Optional<Answer> analyze(UUID deploymentId, UUID userId) {
    if (!ai.enabled()) {
      return Optional.empty();
    }
    try {
      return Optional.of(assistant.analyzeDeployment(deploymentId, userId));
    } catch (ExternalServiceException e) {
      // No model configured (503) or the AI service is down: the rule-based summary still helps.
      return Optional.empty();
    }
  }

  private static void putHealth(Map<String, Object> target, HealthSummary health) {
    if (health != null && health.checks() > 0) {
      putIfPresent(target, "uptimePercent", round(health.uptimePercent()));
      putIfPresent(target, "errorRatePercent", round(health.errorRatePercent()));
      putIfPresent(target, "p95ResponseTimeMs", health.p95ResponseTimeMs());
    }
  }

  private static PageRequest recent(int size) {
    return PageRequest.of(0, size, Sort.by(Sort.Direction.DESC, "createdAt"));
  }

  private static String where(AgentAction action) {
    return action.getEnvironmentType() == null
        ? "the environment"
        : capitalize(action.getEnvironmentType().name());
  }

  static String label(EnvironmentResponse environment) {
    return capitalize(environment.type().name());
  }

  private static String capitalize(String name) {
    return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
  }

  private static Double round(Double value) {
    return value == null ? null : Math.round(value * 10) / 10.0;
  }

  private static String shortSha(String sha) {
    return sha == null ? null : sha.substring(0, Math.min(7, sha.length()));
  }

  private static String shortId(UUID id) {
    return id.toString().substring(0, 8);
  }

  private static void putIfPresent(Map<String, Object> map, String key, Object value) {
    if (value != null) {
      map.put(key, value);
    }
  }
}
