package com.cloudflow.agent.domain;

import com.cloudflow.common.persistence.BaseEntity;
import com.cloudflow.environment.domain.EnvironmentType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One tool the agent proposed or ran, with its validated arguments, status and result. The
 * correlation id appears in audit records and logs so the whole trail can be followed.
 */
@Entity
@Table(name = "agent_actions")
public class AgentAction extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID sessionId;

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  @Column(updatable = false)
  private UUID environmentId;

  @Enumerated(EnumType.STRING)
  @Column(updatable = false, length = 20)
  private EnvironmentType environmentType;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 40)
  private AgentTool toolName;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "arguments_json", nullable = false, updatable = false)
  private Map<String, String> arguments;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private AgentActionStatus status;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 10)
  private RiskLevel risk;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 10)
  private PlannerMode plannerMode;

  @Column(updatable = false)
  private UUID requestedBy;

  private String resultSummary;

  /** Structured result for the UI: only strings, numbers, booleans, lists and maps. */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "result_json")
  private Map<String, Object> result;

  private UUID deploymentId;

  @Column(nullable = false, updatable = false)
  private UUID correlationId;

  private Instant completedAt;

  protected AgentAction() {}

  public AgentAction(
      AgentSession session,
      UUID environmentId,
      EnvironmentType environmentType,
      AgentTool tool,
      Map<String, String> arguments,
      RiskLevel risk,
      PlannerMode plannerMode,
      UUID requestedBy) {
    this.sessionId = session.getId();
    this.organizationId = session.getOrganizationId();
    this.projectId = session.getProjectId();
    this.environmentId = environmentId;
    this.environmentType = environmentType;
    this.toolName = tool;
    this.arguments = Map.copyOf(arguments);
    this.risk = risk;
    this.plannerMode = plannerMode;
    this.requestedBy = requestedBy;
    this.status = tool.mutates() ? AgentActionStatus.AWAITING_APPROVAL : AgentActionStatus.RUNNING;
    this.correlationId = UUID.randomUUID();
  }

  public void succeed(String summary, Map<String, Object> result, UUID deploymentId, Instant at) {
    this.status = AgentActionStatus.SUCCEEDED;
    this.resultSummary = summary;
    this.result = result;
    this.deploymentId = deploymentId;
    this.completedAt = at;
  }

  public void fail(String summary, Instant at) {
    this.status = AgentActionStatus.FAILED;
    this.resultSummary = summary;
    this.completedAt = at;
  }

  public void close(AgentActionStatus finalStatus, String summary, Instant at) {
    this.status = finalStatus;
    this.resultSummary = summary;
    this.completedAt = at;
  }

  public UUID getSessionId() {
    return sessionId;
  }

  public UUID getOrganizationId() {
    return organizationId;
  }

  public UUID getProjectId() {
    return projectId;
  }

  public UUID getEnvironmentId() {
    return environmentId;
  }

  public EnvironmentType getEnvironmentType() {
    return environmentType;
  }

  public AgentTool getToolName() {
    return toolName;
  }

  public Map<String, String> getArguments() {
    return arguments;
  }

  public AgentActionStatus getStatus() {
    return status;
  }

  public RiskLevel getRisk() {
    return risk;
  }

  public PlannerMode getPlannerMode() {
    return plannerMode;
  }

  public UUID getRequestedBy() {
    return requestedBy;
  }

  public String getResultSummary() {
    return resultSummary;
  }

  public Map<String, Object> getResult() {
    return result;
  }

  public UUID getDeploymentId() {
    return deploymentId;
  }

  public UUID getCorrelationId() {
    return correlationId;
  }

  public Instant getCompletedAt() {
    return completedAt;
  }
}
