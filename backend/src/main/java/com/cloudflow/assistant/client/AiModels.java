package com.cloudflow.assistant.client;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request and response bodies of the internal AI service API (camelCase JSON). */
public final class AiModels {

  private AiModels() {}

  public record KnowledgeDocument(
      String sourceType,
      String sourceRef,
      UUID environmentId,
      UUID deploymentId,
      String content,
      Map<String, String> metadata) {}

  public record IndexRequest(
      UUID projectId, List<KnowledgeDocument> documents, boolean replaceAll) {}

  public record IndexResult(int indexed, int unchanged, int removed, int chunks) {}

  public record KnowledgeStats(int documents, int chunks, String lastIndexedAt) {}

  public record Evidence(String source, String reference, String excerpt) {}

  public record Answer(
      String answer,
      String likelyCause,
      List<Evidence> evidence,
      List<String> recommendedActions,
      String confidence,
      String confidenceExplanation) {}

  public record QueryRequest(
      UUID projectId, UUID environmentId, String question, Map<String, Object> liveContext) {}

  public record AnalysisRequest(
      UUID projectId,
      UUID environmentId,
      Map<String, Object> deployment,
      List<String> logs,
      Map<String, Object> configuration,
      Map<String, Object> previousSuccessful,
      String dockerfile) {}

  public record GenerationRequest(
      UUID projectId, UUID environmentId, Map<String, Object> context, String instructions) {}

  public record GeneratedArtifact(String filePath, String content, String explanation) {}

  /** The project's environments as the agent planner sees them: no ids, no secrets. */
  public record AgentEnvironment(String type, String branch) {}

  public record AgentPlanRequest(String message, List<AgentEnvironment> environments) {}

  public record AgentPlanArguments(
      String environment, String commitSha, Integer minReplicas, Integer maxReplicas) {}

  /** A proposal only; the backend validates the tool and arguments before anything runs. */
  public record AgentPlan(String reply, String tool, AgentPlanArguments arguments, String mode) {}

  /** Measured evidence of one cost recommendation; the AI explains it, it never adds numbers. */
  public record CostExplainRequest(
      String recommendationType,
      String title,
      java.util.Map<String, Object> evidence,
      double savingsLow,
      double savingsHigh,
      String currency) {}

  /**
   * @param mode LLM or RULES (deterministic template when no model is configured)
   */
  public record CostExplanation(String explanation, String mode) {}
}
