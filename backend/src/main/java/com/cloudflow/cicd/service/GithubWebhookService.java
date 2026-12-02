package com.cloudflow.cicd.service;

import com.cloudflow.cicd.config.CicdProperties;
import com.cloudflow.cicd.domain.GithubPullRequestEvent;
import com.cloudflow.cicd.domain.Pipeline;
import com.cloudflow.cicd.repository.PipelineRepository;
import com.cloudflow.cicd.repository.PipelineRunRepository;
import com.cloudflow.cicd.repository.WebhookDeliveryRepository;
import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.common.exception.UnauthorizedException;
import com.cloudflow.github.client.GithubModels.WorkflowJob;
import com.cloudflow.github.client.GithubModels.WorkflowRun;
import com.cloudflow.project.service.ProjectLookupService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives GitHub {@code workflow_run} and {@code workflow_job} webhooks so pipeline status updates
 * in real time, and {@code pull_request} webhooks that drive preview environments. Payloads are
 * authenticated with the shared-secret HMAC signature GitHub sends in {@code X-Hub-Signature-256};
 * each delivery id ({@code X-GitHub-Delivery}) is processed once.
 */
@Service
public class GithubWebhookService {

  private static final Logger log = LoggerFactory.getLogger(GithubWebhookService.class);
  private static final String SIGNATURE_PREFIX = "sha256=";

  private final CicdProperties properties;
  private final JsonMapper jsonMapper;
  private final ProjectLookupService projects;
  private final PipelineRepository pipelineRepository;
  private final PipelineRunRepository runRepository;
  private final PipelineRunSyncService syncService;
  private final WebhookDeliveryRepository deliveries;
  private final ApplicationEventPublisher events;

  public GithubWebhookService(
      CicdProperties properties,
      JsonMapper jsonMapper,
      ProjectLookupService projects,
      PipelineRepository pipelineRepository,
      PipelineRunRepository runRepository,
      PipelineRunSyncService syncService,
      WebhookDeliveryRepository deliveries,
      ApplicationEventPublisher events) {
    this.deliveries = deliveries;
    this.events = events;
    this.properties = properties;
    this.jsonMapper = jsonMapper;
    this.projects = projects;
    this.pipelineRepository = pipelineRepository;
    this.runRepository = runRepository;
    this.syncService = syncService;
  }

  /**
   * @return whether the event updated a tracked pipeline
   * @throws ResourceNotFoundException when webhooks are not configured
   * @throws UnauthorizedException when the signature is missing or wrong
   */
  @Transactional
  public boolean handle(String event, byte[] payload, String signature, String deliveryId) {
    if (!properties.webhooksEnabled()) {
      throw new ResourceNotFoundException("Webhook endpoint", "github");
    }
    verifySignature(payload, signature);
    String type = event == null ? "" : event;
    if (deliveryId != null && !deliveryId.isBlank()) {
      String action = jsonMapper.readTree(payload).path("action").asString(null);
      if (!deliveries.recordIfNew(truncate(deliveryId, 100), truncate(type, 50), action)) {
        log.info("Ignoring redelivered GitHub webhook {}", deliveryId);
        return false;
      }
    }
    return switch (type) {
      case "workflow_run" -> handleRun(jsonMapper.readValue(payload, WorkflowRunEvent.class));
      case "workflow_job" -> handleJob(jsonMapper.readValue(payload, WorkflowJobEvent.class));
      case "pull_request" -> handlePullRequest(deliveryId, jsonMapper.readTree(payload));
      default -> false; // ping and unrelated events are acknowledged and ignored
    };
  }

  private boolean handlePullRequest(String deliveryId, JsonNode payload) {
    String repository = payload.path("repository").path("full_name").asString(null);
    JsonNode pullRequest = payload.path("pull_request");
    if (repository == null || pullRequest.isMissingNode()) {
      return false;
    }
    List<UUID> projectIds = projects.findIdsByRepositoryFullName(repository);
    if (projectIds.isEmpty()) {
      return false;
    }
    events.publishEvent(
        new GithubPullRequestEvent(
            deliveryId,
            payload.path("action").asString(""),
            projectIds,
            payload.path("number").asInt(pullRequest.path("number").asInt()),
            pullRequest.path("title").asString(null),
            pullRequest.path("html_url").asString(null),
            pullRequest.path("user").path("login").asString(null),
            pullRequest.path("head").path("ref").asString(null),
            pullRequest.path("head").path("sha").asString(null),
            pullRequest.path("merged").asBoolean(false)));
    return true;
  }

  private static String truncate(String value, int max) {
    return value.length() > max ? value.substring(0, max) : value;
  }

  private boolean handleRun(WorkflowRunEvent event) {
    Optional<Pipeline> pipeline = findPipeline(event.repository(), event.workflowRun().path());
    pipeline.ifPresent(found -> syncService.upsertRun(found.getId(), event.workflowRun()));
    return pipeline.isPresent();
  }

  private boolean handleJob(WorkflowJobEvent event) {
    return runRepository
        .findByGithubRunId(event.workflowJob().runId())
        .map(
            run -> {
              syncService.upsertJob(run.getId(), event.workflowJob());
              return true;
            })
        .orElse(false);
  }

  private Optional<Pipeline> findPipeline(RepositoryRef repository, String workflowPath) {
    if (repository == null || workflowPath == null) {
      return Optional.empty();
    }
    List<UUID> projectIds = projects.findIdsByRepositoryFullName(repository.fullName());
    if (projectIds.isEmpty()) {
      return Optional.empty();
    }
    return pipelineRepository.findFirstByProjectIdInAndWorkflowPath(projectIds, workflowPath);
  }

  void verifySignature(byte[] payload, String signature) {
    if (signature == null || !signature.startsWith(SIGNATURE_PREFIX)) {
      throw new UnauthorizedException("Missing webhook signature");
    }
    byte[] expected = hmacSha256(payload);
    byte[] provided;
    try {
      provided = HexFormat.of().parseHex(signature.substring(SIGNATURE_PREFIX.length()));
    } catch (IllegalArgumentException e) {
      throw new UnauthorizedException("Malformed webhook signature");
    }
    // Constant-time comparison to avoid leaking the expected signature through timing.
    if (!MessageDigest.isEqual(expected, provided)) {
      log.warn("Rejected GitHub webhook with an invalid signature");
      throw new UnauthorizedException("Invalid webhook signature");
    }
  }

  private byte[] hmacSha256(byte[] payload) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(
          new SecretKeySpec(
              properties.webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return mac.doFinal(payload);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
    }
  }

  record RepositoryRef(@JsonProperty("full_name") String fullName) {}

  record WorkflowRunEvent(
      String action,
      @JsonProperty("workflow_run") WorkflowRun workflowRun,
      RepositoryRef repository) {}

  record WorkflowJobEvent(
      String action,
      @JsonProperty("workflow_job") WorkflowJob workflowJob,
      RepositoryRef repository) {}
}
