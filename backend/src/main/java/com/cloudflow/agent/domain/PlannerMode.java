package com.cloudflow.agent.domain;

/** Who chose the tool: the language model, or the AI service's deterministic keyword rules. */
public enum PlannerMode {
  LLM,
  RULES
}
