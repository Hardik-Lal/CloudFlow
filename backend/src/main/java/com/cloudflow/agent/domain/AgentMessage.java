package com.cloudflow.agent.domain;

import com.cloudflow.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;

/** A message in a session. Content is stored with secret-looking values redacted. */
@Entity
@Table(name = "agent_messages")
public class AgentMessage extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID sessionId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 10)
  private MessageRole role;

  @Column(name = "content_redacted", nullable = false, updatable = false)
  private String content;

  private UUID actionId;

  @Column(updatable = false)
  private UUID clientMessageId;

  protected AgentMessage() {}

  public AgentMessage(
      UUID sessionId, MessageRole role, String content, UUID actionId, UUID clientMessageId) {
    this.sessionId = sessionId;
    this.role = role;
    this.content = content;
    this.actionId = actionId;
    this.clientMessageId = clientMessageId;
  }

  public UUID getSessionId() {
    return sessionId;
  }

  public MessageRole getRole() {
    return role;
  }

  public String getContent() {
    return content;
  }

  public UUID getActionId() {
    return actionId;
  }

  public UUID getClientMessageId() {
    return clientMessageId;
  }
}
