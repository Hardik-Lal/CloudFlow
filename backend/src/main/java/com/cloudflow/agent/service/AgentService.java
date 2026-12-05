package com.cloudflow.agent.service;

import com.cloudflow.agent.domain.AgentAction;
import com.cloudflow.agent.domain.AgentActionApproval;
import com.cloudflow.agent.domain.AgentActionStatus;
import com.cloudflow.agent.domain.AgentMessage;
import com.cloudflow.agent.domain.AgentSession;
import com.cloudflow.agent.domain.AgentTool;
import com.cloudflow.agent.domain.ApprovalStatus;
import com.cloudflow.agent.domain.MessageRole;
import com.cloudflow.agent.domain.PlannerMode;
import com.cloudflow.agent.domain.RiskLevel;
import com.cloudflow.agent.dto.AgentActionResponse;
import com.cloudflow.agent.dto.AgentMessageResponse;
import com.cloudflow.agent.dto.AgentSessionResponse;
import com.cloudflow.agent.dto.AgentTurnResponse;
import com.cloudflow.agent.dto.SendMessageRequest;
import com.cloudflow.agent.repository.AgentActionApprovalRepository;
import com.cloudflow.agent.repository.AgentActionRepository;
import com.cloudflow.agent.repository.AgentMessageRepository;
import com.cloudflow.agent.repository.AgentSessionRepository;
import com.cloudflow.assistant.client.AiModels.AgentEnvironment;
import com.cloudflow.assistant.client.AiModels.AgentPlan;
import com.cloudflow.assistant.client.AiModels.AgentPlanRequest;
import com.cloudflow.assistant.client.AiServiceClient;
import com.cloudflow.audit.domain.AuditAction;
import com.cloudflow.audit.service.AuditLogger;
import com.cloudflow.common.exception.ConflictException;
import com.cloudflow.common.exception.ExternalServiceException;
import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.common.exception.UnprocessableException;
import com.cloudflow.environment.domain.EnvironmentType;
import com.cloudflow.environment.dto.EnvironmentResponse;
import com.cloudflow.environment.service.EnvironmentAccessService;
import com.cloudflow.environment.service.EnvironmentService;
import com.cloudflow.organization.domain.Permission;
import com.cloudflow.organization.domain.Role;
import com.cloudflow.project.dto.ProjectRef;
import com.cloudflow.project.service.ProjectAccessService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * The AI DevOps agent. The AI service only proposes one allowlisted tool; this service is the
 * source of truth: it resolves the environment inside the project, checks permissions, holds
 * mutating actions for approval, re-checks permissions immediately before running them, and records
 * everything (see docs/agent.md).
 */
@Service
public class AgentService {

  private static final Logger log = LoggerFactory.getLogger(AgentService.class);
  private static final Pattern COMMIT_SHA = Pattern.compile("^[0-9a-f]{7,40}$");

  private final AgentSessionRepository sessions;
  private final AgentMessageRepository messages;
  private final AgentActionRepository actions;
  private final AgentActionApprovalRepository approvals;
  private final AgentToolExecutor executor;
  private final AiServiceClient ai;
  private final ProjectAccessService projectAccess;
  private final EnvironmentAccessService environmentAccess;
  private final EnvironmentService environments;
  private final AuditLogger audit;
  private final Clock clock;
  private final Duration approvalTtl;

  public AgentService(
      AgentSessionRepository sessions,
      AgentMessageRepository messages,
      AgentActionRepository actions,
      AgentActionApprovalRepository approvals,
      AgentToolExecutor executor,
      AiServiceClient ai,
      ProjectAccessService projectAccess,
      EnvironmentAccessService environmentAccess,
      EnvironmentService environments,
      AuditLogger audit,
      Clock clock,
      @Value("${cloudflow.agent.approval-ttl:PT15M}") Duration approvalTtl) {
    this.sessions = sessions;
    this.messages = messages;
    this.actions = actions;
    this.approvals = approvals;
    this.executor = executor;
    this.ai = ai;
    this.projectAccess = projectAccess;
    this.environmentAccess = environmentAccess;
    this.environments = environments;
    this.audit = audit;
    this.clock = clock;
    this.approvalTtl = approvalTtl;
  }

  // ---------------------------------------------------------------- sessions

  public AgentSessionResponse createSession(UUID projectId, UUID userId) {
    ProjectRef project = projectAccess.requirePermission(projectId, userId, Permission.AI_USE);
    return AgentSessionResponse.summary(
        sessions.save(new AgentSession(project.organizationId(), projectId, userId)));
  }

  public List<AgentSessionResponse> listSessions(UUID projectId, UUID userId) {
    projectAccess.requirePermission(projectId, userId, Permission.AI_USE);
    return sessions.findTop20ByProjectIdAndUserIdOrderByUpdatedAtDesc(projectId, userId).stream()
        .map(AgentSessionResponse::summary)
        .toList();
  }

  public AgentSessionResponse getSession(UUID sessionId, UUID userId) {
    AgentSession session = ownedSession(sessionId, userId);
    Role role =
        projectAccess.requirePermission(session.getProjectId(), userId, Permission.AI_USE).role();
    List<AgentAction> sessionActions = actions.findAllBySessionIdOrderByCreatedAtAsc(sessionId);
    return AgentSessionResponse.of(
        session,
        messages.findAllBySessionIdOrderByCreatedAtAsc(sessionId).stream()
            .map(AgentMessageResponse::from)
            .toList(),
        responses(sessionActions, role));
  }

  // ---------------------------------------------------------------- messages

  public AgentTurnResponse send(UUID sessionId, UUID userId, SendMessageRequest request) {
    AgentSession session = ownedSession(sessionId, userId);
    ProjectRef project =
        projectAccess.requirePermission(session.getProjectId(), userId, Permission.AI_USE);

    if (request.clientMessageId() != null) {
      Optional<AgentTurnResponse> earlier =
          replay(session, request.clientMessageId(), project.role());
      if (earlier.isPresent()) {
        return earlier.get();
      }
    }

    String content = AgentRedactor.redact(request.content().strip());
    AgentMessage userMessage =
        new AgentMessage(sessionId, MessageRole.USER, content, null, request.clientMessageId());
    List<EnvironmentResponse> projectEnvironments =
        environments.list(session.getProjectId(), userId);

    AgentPlan plan;
    try {
      plan =
          ai.planAgent(
              new AgentPlanRequest(
                  content,
                  projectEnvironments.stream()
                      .map(e -> new AgentEnvironment(e.type().name(), e.branch()))
                      .toList()));
    } catch (ExternalServiceException e) {
      log.warn("Agent planning unavailable: {}", e.getMessage());
      return reply(
          session,
          userMessage,
          "The AI service is unavailable right now, so I can't act on that. Please try again.",
          null,
          project.role(),
          "NONE");
    }
    PlannerMode mode = "LLM".equals(plan.mode()) ? PlannerMode.LLM : PlannerMode.RULES;
    Optional<AgentTool> tool = AgentTool.fromWireName(plan.tool());
    if (tool.isEmpty()) {
      return reply(session, userMessage, plan.reply(), null, project.role(), mode.name());
    }

    String requestedType = plan.arguments() == null ? null : plan.arguments().environment();
    Resolution resolution =
        resolveEnvironment(tool.get(), requestedType, request.environmentId(), projectEnvironments);
    if (resolution.problem() != null) {
      return reply(session, userMessage, resolution.problem(), null, project.role(), mode.name());
    }
    String commitSha =
        tool.get() == AgentTool.DEPLOY_PROJECT && plan.arguments() != null
            ? validCommit(plan.arguments().commitSha())
            : null;
    Integer minReplicas = plan.arguments() == null ? null : plan.arguments().minReplicas();
    Integer maxReplicas = plan.arguments() == null ? null : plan.arguments().maxReplicas();

    return tool.get().mutates()
        ? propose(
            session,
            userMessage,
            tool.get(),
            resolution.environment(),
            commitSha,
            minReplicas,
            maxReplicas,
            mode,
            userId,
            project)
        : runReadTool(
            session, userMessage, tool.get(), resolution.environment(), mode, userId, project);
  }

  private AgentTurnResponse runReadTool(
      AgentSession session,
      AgentMessage userMessage,
      AgentTool tool,
      EnvironmentResponse environment,
      PlannerMode mode,
      UUID userId,
      ProjectRef project) {
    if (!permitted(tool, environment, session.getProjectId(), userId, false)) {
      return denied(session, userMessage, tool, environment, Map.of(), mode, userId, project);
    }
    AgentAction action =
        actions.save(
            new AgentAction(
                session,
                environment == null ? null : environment.id(),
                environment == null ? null : environment.type(),
                tool,
                Map.of(),
                RiskLevel.LOW,
                mode,
                userId));
    try {
      ToolResult result = executor.execute(action, userId);
      action.succeed(redact(result.summary()), result.data(), null, clock.instant());
    } catch (RuntimeException e) {
      action.fail(failureMessage(e), clock.instant());
    }
    actions.save(action);
    return reply(
        session, userMessage, action.getResultSummary(), action, project.role(), mode.name());
  }

  private AgentTurnResponse propose(
      AgentSession session,
      AgentMessage userMessage,
      AgentTool tool,
      EnvironmentResponse environment,
      String commitSha,
      Integer minReplicas,
      Integer maxReplicas,
      PlannerMode mode,
      UUID userId,
      ProjectRef project) {
    // Requesting needs the ordinary permission (a Developer may ask for a production deploy);
    // approving a production change needs the production permission.
    if (!permitted(tool, environment, session.getProjectId(), userId, true)) {
      return denied(session, userMessage, tool, environment, Map.of(), mode, userId, project);
    }
    Optional<AgentAction> pending =
        actions.findFirstBySessionIdAndToolNameAndEnvironmentIdAndStatus(
            session.getId(), tool, environment.id(), AgentActionStatus.AWAITING_APPROVAL);
    if (pending.isPresent() && !expireIfDue(pending.get())) {
      return reply(
          session,
          userMessage,
          "That "
              + tool.label().toLowerCase(Locale.ROOT)
              + " is already waiting for approval below.",
          pending.get(),
          project.role(),
          mode.name());
    }

    Map<String, String> arguments;
    try {
      arguments = executor.prepare(tool, environment, commitSha, minReplicas, maxReplicas, userId);
    } catch (ToolFailure e) {
      return reply(session, userMessage, e.getMessage(), null, project.role(), mode.name());
    }
    boolean production = environment.type().isProduction();
    RiskLevel risk =
        production || tool == AgentTool.ROLLBACK_DEPLOYMENT ? RiskLevel.HIGH : RiskLevel.MEDIUM;
    AgentAction action =
        actions.save(
            new AgentAction(
                session,
                environment.id(),
                environment.type(),
                tool,
                arguments,
                risk,
                mode,
                userId));
    Permission required = production ? tool.productionPermission() : tool.permission();
    approvals.save(
        new AgentActionApproval(
            action.getId(), userId, required, clock.instant().plus(approvalTtl)));
    auditAction(action, userId, AuditAction.AGENT_ACTION_PROPOSED, Map.of("risk", risk.name()));

    String text =
        proposalText(tool, environment, arguments)
            + (production
                ? " This changes Production, so it needs approval from someone allowed to deploy"
                    + " to Production."
                : " Approve it to run.");
    return reply(session, userMessage, text, action, project.role(), mode.name());
  }

  private AgentTurnResponse denied(
      AgentSession session,
      AgentMessage userMessage,
      AgentTool tool,
      EnvironmentResponse environment,
      Map<String, String> arguments,
      PlannerMode mode,
      UUID userId,
      ProjectRef project) {
    AgentAction action =
        new AgentAction(
            session,
            environment == null ? null : environment.id(),
            environment == null ? null : environment.type(),
            tool,
            arguments,
            tool.mutates() ? RiskLevel.MEDIUM : RiskLevel.LOW,
            mode,
            userId);
    String text =
        "Your role ("
            + project.role()
            + ") does not allow \""
            + tool.label()
            + "\""
            + (environment == null ? "" : " in " + AgentToolExecutor.label(environment))
            + ". Ask an Owner or Admin.";
    action.close(AgentActionStatus.REJECTED, text, clock.instant());
    actions.save(action);
    auditAction(
        action, userId, AuditAction.AGENT_ACTION_DENIED, Map.of("role", project.role().name()));
    return reply(session, userMessage, text, action, project.role(), mode.name());
  }

  // ---------------------------------------------------------------- approvals

  public AgentActionResponse getAction(UUID actionId, UUID userId) {
    AgentAction action = load(actionId);
    Role role =
        projectAccess.requirePermission(action.getProjectId(), userId, Permission.AI_USE).role();
    expireIfDue(action);
    return response(load(actionId), role);
  }

  /** Mutating actions in the project waiting for a decision, for whoever can approve them. */
  public List<AgentActionResponse> pendingApprovals(UUID projectId, UUID userId) {
    Role role = projectAccess.requirePermission(projectId, userId, Permission.AI_USE).role();
    List<AgentAction> pending =
        actions
            .findAllByProjectIdAndStatusOrderByCreatedAtAsc(
                projectId, AgentActionStatus.AWAITING_APPROVAL)
            .stream()
            .filter(a -> !expireIfDue(a))
            .toList();
    return responses(pending, role);
  }

  public AgentActionResponse approve(UUID actionId, UUID approverId) {
    AgentAction action = load(actionId);
    projectAccess.requirePermission(action.getProjectId(), approverId, Permission.AI_USE);
    AgentActionApproval approval = approvalOf(action);
    // The approver must hold the approval's permission for this environment, checked now.
    environmentAccess.require(
        action.getEnvironmentId(),
        approverId,
        approval.getRequiredPermission(),
        approval.getRequiredPermission());
    requireAwaiting(action);
    if (expireIfDue(action)) {
      throw new ConflictException("This approval expired. Ask the agent again.");
    }
    if (actions.transition(
            actionId, AgentActionStatus.AWAITING_APPROVAL, AgentActionStatus.APPROVED)
        == 0) {
      throw new ConflictException("This action was already decided");
    }
    approval.decide(ApprovalStatus.APPROVED, approverId, clock.instant());
    approvals.save(approval);
    action = load(actionId);
    auditAction(action, approverId, AuditAction.AGENT_ACTION_APPROVED, Map.of());

    actions.transition(actionId, AgentActionStatus.APPROVED, AgentActionStatus.RUNNING);
    action = load(actionId);
    try {
      // The requester must still be allowed to ask for this (roles can change while waiting).
      projectAccess.requirePermission(
          action.getProjectId(), action.getRequestedBy(), action.getToolName().permission());
      ToolResult result = executor.execute(action, approverId);
      action.succeed(
          redact(result.summary()), result.data(), result.deploymentId(), clock.instant());
      actions.save(action);
      auditAction(
          action,
          approverId,
          AuditAction.AGENT_ACTION_EXECUTED,
          result.deploymentId() == null
              ? Map.of()
              : Map.of("deploymentId", result.deploymentId().toString()));
    } catch (RuntimeException e) {
      action.fail(redact(failureMessage(e)), clock.instant());
      actions.save(action);
      auditAction(
          action,
          approverId,
          AuditAction.AGENT_ACTION_FAILED,
          Map.of("error", truncate(e.getMessage())));
    }
    messages.save(
        new AgentMessage(
            action.getSessionId(),
            MessageRole.AGENT,
            (action.getStatus() == AgentActionStatus.SUCCEEDED ? "Done. " : "It failed: ")
                + action.getResultSummary(),
            action.getId(),
            null));
    Role role =
        projectAccess
            .requirePermission(action.getProjectId(), approverId, Permission.AI_USE)
            .role();
    return response(action, role);
  }

  public AgentActionResponse reject(UUID actionId, UUID userId) {
    AgentAction action = load(actionId);
    Role role =
        projectAccess.requirePermission(action.getProjectId(), userId, Permission.AI_USE).role();
    AgentActionApproval approval = approvalOf(action);
    boolean requester = userId.equals(action.getRequestedBy());
    if (!requester) {
      // Anyone who could approve may also reject.
      environmentAccess.require(
          action.getEnvironmentId(),
          userId,
          approval.getRequiredPermission(),
          approval.getRequiredPermission());
    }
    requireAwaiting(action);
    if (actions.transition(
            actionId, AgentActionStatus.AWAITING_APPROVAL, AgentActionStatus.REJECTED)
        == 0) {
      throw new ConflictException("This action was already decided");
    }
    approval.decide(ApprovalStatus.REJECTED, userId, clock.instant());
    approvals.save(approval);
    action = load(actionId);
    action.close(
        AgentActionStatus.REJECTED,
        requester ? "Cancelled." : "Rejected by an approver.",
        clock.instant());
    actions.save(action);
    auditAction(action, userId, AuditAction.AGENT_ACTION_REJECTED, Map.of());
    messages.save(
        new AgentMessage(
            action.getSessionId(),
            MessageRole.AGENT,
            "OK, I won't run \""
                + action.getToolName().label()
                + "\". "
                + action.getResultSummary(),
            action.getId(),
            null));
    return response(action, role);
  }

  // ---------------------------------------------------------------- helpers

  /** The environment a tool runs against, or a question back to the user. */
  record Resolution(EnvironmentResponse environment, String problem) {}

  static Resolution resolveEnvironment(
      AgentTool tool,
      String requestedType,
      UUID selectedEnvironmentId,
      List<EnvironmentResponse> projectEnvironments) {
    if (requestedType != null) {
      EnvironmentType type;
      try {
        type = EnvironmentType.valueOf(requestedType);
      } catch (IllegalArgumentException e) {
        return new Resolution(null, "I don't know the environment \"" + requestedType + "\".");
      }
      return projectEnvironments.stream()
          .filter(e -> e.type() == type)
          .findFirst()
          .map(e -> new Resolution(e, null))
          .orElseGet(
              () ->
                  new Resolution(
                      null,
                      "This project has no "
                          + type.name().charAt(0)
                          + type.name().substring(1).toLowerCase(Locale.ROOT)
                          + " environment."));
    }
    if (selectedEnvironmentId != null) {
      // Only an environment of this project; an id from elsewhere is ignored.
      Optional<EnvironmentResponse> selected =
          projectEnvironments.stream()
              .filter(e -> e.id().equals(selectedEnvironmentId))
              .findFirst();
      if (selected.isPresent()) {
        return new Resolution(selected.get(), null);
      }
    }
    if (projectEnvironments.size() == 1) {
      return new Resolution(projectEnvironments.getFirst(), null);
    }
    if (!tool.needsEnvironment()) {
      return new Resolution(null, null);
    }
    if (projectEnvironments.isEmpty()) {
      return new Resolution(null, "This project has no environments yet. Create one first.");
    }
    return new Resolution(
        null,
        "Which environment? This project has "
            + projectEnvironments.stream()
                .map(AgentToolExecutor::label)
                .collect(Collectors.joining(", "))
            + ".");
  }

  /** Whether the user may run (or, for mutating tools, request) the tool. */
  private boolean permitted(
      AgentTool tool,
      EnvironmentResponse environment,
      UUID projectId,
      UUID userId,
      boolean request) {
    try {
      if (environment == null || request) {
        projectAccess.requirePermission(projectId, userId, tool.permission());
      } else {
        environmentAccess.require(
            environment.id(), userId, tool.permission(), tool.productionPermission());
      }
      return true;
    } catch (AccessDeniedException e) {
      return false;
    }
  }

  private static String proposalText(
      AgentTool tool, EnvironmentResponse environment, Map<String, String> arguments) {
    String where = AgentToolExecutor.label(environment);
    String commit = arguments.get(AgentToolExecutor.ARG_COMMIT);
    String shortCommit = commit == null ? null : commit.substring(0, Math.min(7, commit.length()));
    return switch (tool) {
      case DEPLOY_PROJECT ->
          "I'll deploy "
              + (shortCommit != null
                  ? "commit " + shortCommit
                  : "the latest commit of " + environment.branch())
              + " to "
              + where
              + ".";
      case RESTART_SERVICE ->
          "I'll restart " + where + " by redeploying the running commit " + shortCommit + ".";
      case ROLLBACK_DEPLOYMENT ->
          "I'll roll "
              + where
              + " back to the previous successful deployment"
              + (shortCommit != null ? " (commit " + shortCommit + ")" : "")
              + ".";
      case SCALE_SERVICE -> {
        String min = arguments.get(AgentToolExecutor.ARG_MIN_REPLICAS);
        String max = arguments.get(AgentToolExecutor.ARG_MAX_REPLICAS);
        yield "I'll set autoscaling of "
            + where
            + " to "
            + (min.equals(max) ? min + " replica(s)" : min + "–" + max + " replicas")
            + " at "
            + arguments.get(AgentToolExecutor.ARG_CPU_TARGET)
            + "% CPU.";
      }
      default -> tool.label() + " in " + where + ".";
    };
  }

  private AgentTurnResponse reply(
      AgentSession session,
      AgentMessage userMessage,
      String text,
      AgentAction action,
      Role role,
      String plannerMode) {
    session.titleFrom(userMessage.getContent());
    sessions.save(session);
    AgentMessage savedUser = messages.save(userMessage);
    AgentMessage agentMessage =
        messages.save(
            new AgentMessage(
                session.getId(),
                MessageRole.AGENT,
                redact(text),
                action == null ? null : action.getId(),
                null));
    return new AgentTurnResponse(
        AgentMessageResponse.from(savedUser),
        AgentMessageResponse.from(agentMessage),
        action == null ? null : response(action, role),
        plannerMode);
  }

  /** The stored answer to a message the client already sent. */
  private Optional<AgentTurnResponse> replay(
      AgentSession session, UUID clientMessageId, Role role) {
    return messages
        .findBySessionIdAndClientMessageId(session.getId(), clientMessageId)
        .map(
            userMessage -> {
              Optional<AgentMessage> answer =
                  messages
                      .findFirstBySessionIdAndRoleAndCreatedAtGreaterThanEqualOrderByCreatedAtAsc(
                          session.getId(), MessageRole.AGENT, userMessage.getCreatedAt());
              AgentAction action =
                  answer.map(AgentMessage::getActionId).flatMap(actions::findById).orElse(null);
              return new AgentTurnResponse(
                  AgentMessageResponse.from(userMessage),
                  answer.map(AgentMessageResponse::from).orElse(null),
                  action == null ? null : response(action, role),
                  action == null ? "NONE" : action.getPlannerMode().name());
            });
  }

  /** Marks an awaiting action expired if its approval window passed; returns whether it did. */
  private boolean expireIfDue(AgentAction action) {
    if (action.getStatus() != AgentActionStatus.AWAITING_APPROVAL) {
      return false;
    }
    AgentActionApproval approval = approvalOf(action);
    Instant now = clock.instant();
    if (!approval.isExpired(now)
        || actions.transition(
                action.getId(), AgentActionStatus.AWAITING_APPROVAL, AgentActionStatus.EXPIRED)
            == 0) {
      return false;
    }
    approval.decide(ApprovalStatus.EXPIRED, null, now);
    approvals.save(approval);
    AgentAction expired = load(action.getId());
    expired.close(AgentActionStatus.EXPIRED, "The approval window passed.", now);
    actions.save(expired);
    auditAction(expired, null, AuditAction.AGENT_ACTION_EXPIRED, Map.of());
    return true;
  }

  private void requireAwaiting(AgentAction action) {
    if (action.getStatus() != AgentActionStatus.AWAITING_APPROVAL) {
      throw new ConflictException(
          "This action is "
              + action.getStatus().name().toLowerCase(Locale.ROOT)
              + ", not awaiting approval");
    }
  }

  private List<AgentActionResponse> responses(List<AgentAction> list, Role role) {
    Map<UUID, AgentActionApproval> byAction =
        approvals.findAllByActionIdIn(list.stream().map(AgentAction::getId).toList()).stream()
            .collect(Collectors.toMap(AgentActionApproval::getActionId, Function.identity()));
    return list.stream().map(a -> response(a, byAction.get(a.getId()), role)).toList();
  }

  private AgentActionResponse response(AgentAction action, Role role) {
    return response(action, approvals.findByActionId(action.getId()).orElse(null), role);
  }

  private static AgentActionResponse response(
      AgentAction action, AgentActionApproval approval, Role role) {
    boolean canApprove =
        approval != null
            && action.getStatus() == AgentActionStatus.AWAITING_APPROVAL
            && role.has(approval.getRequiredPermission());
    return AgentActionResponse.from(action, approval, canApprove);
  }

  private void auditAction(
      AgentAction action, UUID actorId, AuditAction auditAction, Map<String, String> extra) {
    Map<String, String> details = new LinkedHashMap<>();
    details.put("tool", action.getToolName().wireName());
    details.put("correlationId", action.getCorrelationId().toString());
    details.put("plannerMode", action.getPlannerMode().name());
    if (action.getEnvironmentType() != null) {
      details.put("environment", action.getEnvironmentType().name());
    }
    action.getArguments().forEach(details::put);
    details.putAll(extra);
    audit.record(
        action.getOrganizationId(), actorId, auditAction, "agent_action", action.getId(), details);
  }

  private AgentSession ownedSession(UUID sessionId, UUID userId) {
    return sessions
        .findById(sessionId)
        .filter(session -> session.getUserId().equals(userId))
        .orElseThrow(() -> new ResourceNotFoundException("Agent session", sessionId));
  }

  private AgentAction load(UUID actionId) {
    return actions
        .findById(actionId)
        .orElseThrow(() -> new ResourceNotFoundException("Agent action", actionId));
  }

  private AgentActionApproval approvalOf(AgentAction action) {
    return approvals
        .findByActionId(action.getId())
        .orElseThrow(() -> new ConflictException("This action does not need approval"));
  }

  /**
   * A message the user can read. Expected failures (nothing to roll back, no permission, another
   * deployment running, invalid configuration) explain themselves; anything else is logged.
   */
  private static String failureMessage(RuntimeException e) {
    if (e instanceof ToolFailure
        || e instanceof ConflictException
        || e instanceof UnprocessableException
        || e instanceof ResourceNotFoundException
        || e instanceof AccessDeniedException
        || e instanceof ExternalServiceException) {
      return e.getMessage();
    }
    log.error("Agent tool failed unexpectedly", e);
    return "An unexpected error occurred; see the backend logs.";
  }

  private static String validCommit(String sha) {
    return sha != null && COMMIT_SHA.matcher(sha).matches() ? sha : null;
  }

  private static String redact(String text) {
    return AgentRedactor.redact(text);
  }

  private static String truncate(String text) {
    return text == null ? "" : text.length() > 300 ? text.substring(0, 300) : text;
  }
}
