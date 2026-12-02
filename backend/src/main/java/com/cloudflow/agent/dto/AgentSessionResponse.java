package com.cloudflow.agent.dto;

import com.cloudflow.agent.domain.AgentSession;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A session with its messages and actions (empty lists in session listings). */
public record AgentSessionResponse(
    UUID id,
    UUID projectId,
    String title,
    Instant createdAt,
    Instant updatedAt,
    List<AgentMessageResponse> messages,
    List<AgentActionResponse> actions) {

  public static AgentSessionResponse summary(AgentSession session) {
    return of(session, List.of(), List.of());
  }

  public static AgentSessionResponse of(
      AgentSession session,
      List<AgentMessageResponse> messages,
      List<AgentActionResponse> actions) {
    return new AgentSessionResponse(
        session.getId(),
        session.getProjectId(),
        session.getTitle(),
        session.getCreatedAt(),
        session.getUpdatedAt(),
        messages,
        actions);
  }
}
