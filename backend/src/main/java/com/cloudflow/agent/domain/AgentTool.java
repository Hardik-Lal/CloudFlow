package com.cloudflow.agent.domain;

import com.cloudflow.organization.domain.Permission;
import java.util.Arrays;
import java.util.Optional;

/**
 * The allowlist of operations the agent may run. The AI service can only name one of these; what
 * each one does, and the permission it needs, is decided here in the backend.
 */
public enum AgentTool {
  GET_PROJECT_STATUS(
      "get_project_status", "Project status", false, false, Permission.DEPLOYMENT_READ),
  GET_RESOURCE_METRICS(
      "get_resource_metrics", "Resource metrics", false, true, Permission.DEPLOYMENT_READ),
  GET_DEPLOYMENT_LOGS(
      "get_deployment_logs", "Deployment logs", false, false, Permission.DEPLOYMENT_READ),
  EXPLAIN_DEPLOYMENT_FAILURE(
      "explain_deployment_failure",
      "Explain deployment failure",
      false,
      false,
      Permission.DEPLOYMENT_READ),
  DEPLOY_PROJECT("deploy_project", "Deploy", true, true, Permission.DEPLOYMENT_TRIGGER),
  RESTART_SERVICE("restart_service", "Restart", true, true, Permission.DEPLOYMENT_TRIGGER),
  ROLLBACK_DEPLOYMENT(
      "rollback_deployment", "Roll back", true, true, Permission.DEPLOYMENT_TRIGGER),
  SCALE_SERVICE("scale_service", "Scale", true, true, Permission.DEPLOYMENT_TRIGGER);

  private final String wireName;
  private final String label;
  private final boolean mutates;
  private final boolean needsEnvironment;
  private final Permission permission;

  AgentTool(
      String wireName,
      String label,
      boolean mutates,
      boolean needsEnvironment,
      Permission permission) {
    this.wireName = wireName;
    this.label = label;
    this.mutates = mutates;
    this.needsEnvironment = needsEnvironment;
    this.permission = permission;
  }

  /** The snake_case name used by the AI service and the API. */
  public String wireName() {
    return wireName;
  }

  public String label() {
    return label;
  }

  /** Whether the tool changes infrastructure; such tools always wait for approval. */
  public boolean mutates() {
    return mutates;
  }

  /** Whether the tool must target one environment (read tools can look across the project). */
  public boolean needsEnvironment() {
    return needsEnvironment;
  }

  /** The permission for Development and Staging. */
  public Permission permission() {
    return permission;
  }

  /** The permission for Production. */
  public Permission productionPermission() {
    return permission == Permission.DEPLOYMENT_TRIGGER
        ? Permission.DEPLOYMENT_TRIGGER_PRODUCTION
        : permission;
  }

  public static Optional<AgentTool> fromWireName(String name) {
    return Arrays.stream(values()).filter(tool -> tool.wireName.equals(name)).findFirst();
  }
}
