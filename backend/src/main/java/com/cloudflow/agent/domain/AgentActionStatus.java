package com.cloudflow.agent.domain;

/**
 * Lifecycle of an agent action. Read tools go straight to SUCCEEDED or FAILED; mutating tools wait
 * in AWAITING_APPROVAL until a user approves (then APPROVED, RUNNING, SUCCEEDED/FAILED), rejects,
 * or the approval expires.
 */
public enum AgentActionStatus {
  PROPOSED,
  AWAITING_APPROVAL,
  APPROVED,
  RUNNING,
  SUCCEEDED,
  FAILED,
  REJECTED,
  EXPIRED;

  public boolean isFinal() {
    return this == SUCCEEDED || this == FAILED || this == REJECTED || this == EXPIRED;
  }
}
