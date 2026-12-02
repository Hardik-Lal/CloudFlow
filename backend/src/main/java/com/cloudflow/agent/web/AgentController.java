package com.cloudflow.agent.web;

import com.cloudflow.agent.dto.AgentActionResponse;
import com.cloudflow.agent.dto.AgentSessionResponse;
import com.cloudflow.agent.dto.AgentTurnResponse;
import com.cloudflow.agent.dto.SendMessageRequest;
import com.cloudflow.agent.service.AgentService;
import com.cloudflow.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The AI DevOps agent: conversations, proposed actions and their approval. */
@RestController
@RequestMapping("/api/v1")
public class AgentController {

  private final AgentService agent;

  public AgentController(AgentService agent) {
    this.agent = agent;
  }

  @PostMapping("/projects/{projectId}/agent/sessions")
  public ResponseEntity<AgentSessionResponse> createSession(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(agent.createSession(projectId, user.id()));
  }

  @GetMapping("/projects/{projectId}/agent/sessions")
  public List<AgentSessionResponse> sessions(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId) {
    return agent.listSessions(projectId, user.id());
  }

  @GetMapping("/projects/{projectId}/agent/approvals")
  public List<AgentActionResponse> pendingApprovals(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId) {
    return agent.pendingApprovals(projectId, user.id());
  }

  @GetMapping("/agent/sessions/{sessionId}")
  public AgentSessionResponse session(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID sessionId) {
    return agent.getSession(sessionId, user.id());
  }

  @PostMapping("/agent/sessions/{sessionId}/messages")
  public AgentTurnResponse send(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable UUID sessionId,
      @Valid @RequestBody SendMessageRequest request) {
    return agent.send(sessionId, user.id(), request);
  }

  @GetMapping("/agent/actions/{actionId}")
  public AgentActionResponse action(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID actionId) {
    return agent.getAction(actionId, user.id());
  }

  @PostMapping("/agent/actions/{actionId}/approve")
  public AgentActionResponse approve(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID actionId) {
    return agent.approve(actionId, user.id());
  }

  @PostMapping("/agent/actions/{actionId}/reject")
  public AgentActionResponse reject(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID actionId) {
    return agent.reject(actionId, user.id());
  }
}
