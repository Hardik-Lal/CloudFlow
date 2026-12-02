package com.cloudflow.agent.dto;

import com.cloudflow.agent.domain.AgentMessage;
import java.time.Instant;
import java.util.UUID;

public record AgentMessageResponse(
    UUID id, String role, String content, UUID actionId, Instant createdAt) {

  public static AgentMessageResponse from(AgentMessage message) {
    return new AgentMessageResponse(
        message.getId(),
        message.getRole().name(),
        message.getContent(),
        message.getActionId(),
        message.getCreatedAt());
  }
}
