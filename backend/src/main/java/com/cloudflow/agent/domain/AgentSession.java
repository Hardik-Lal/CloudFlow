package com.cloudflow.agent.domain;

import com.cloudflow.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

/** One user's conversation with the agent about one project. Only that user can read it. */
@Entity
@Table(name = "agent_sessions")
public class AgentSession extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  @Column(nullable = false, updatable = false)
  private UUID userId;

  @Column(length = 120)
  private String title;

  protected AgentSession() {}

  public AgentSession(UUID organizationId, UUID projectId, UUID userId) {
    this.organizationId = organizationId;
    this.projectId = projectId;
    this.userId = userId;
  }

  /** Names the session after its first message. */
  public void titleFrom(String message) {
    if (title == null) {
      String clean = message.strip().replaceAll("\\s+", " ");
      title = clean.length() > 120 ? clean.substring(0, 117) + "..." : clean;
    }
  }

  public UUID getOrganizationId() {
    return organizationId;
  }

  public UUID getProjectId() {
    return projectId;
  }

  public UUID getUserId() {
    return userId;
  }

  public String getTitle() {
    return title;
  }
}
