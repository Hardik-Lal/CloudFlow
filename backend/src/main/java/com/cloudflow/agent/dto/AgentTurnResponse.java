package com.cloudflow.agent.dto;

/**
 * The answer to one message.
 *
 * @param action the tool the agent ran or proposed, or {@code null} if it only replied
 * @param plannerMode who chose the tool: "LLM", "RULES", or "NONE" when the AI service was
 *     unavailable
 */
public record AgentTurnResponse(
    AgentMessageResponse userMessage,
    AgentMessageResponse agentMessage,
    AgentActionResponse action,
    String plannerMode) {}
