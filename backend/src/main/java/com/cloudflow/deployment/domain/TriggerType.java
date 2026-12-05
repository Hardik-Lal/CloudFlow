package com.cloudflow.deployment.domain;

public enum TriggerType {
  MANUAL,
  PIPELINE,
  ROLLBACK,
  /** A new version that runs next to the stable one and receives a share of the traffic. */
  CANARY
}
