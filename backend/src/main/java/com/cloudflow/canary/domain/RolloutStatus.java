package com.cloudflow.canary.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * {@code STARTING} (canary building) → {@code PROGRESSING} (stages) → {@code SUCCEEDED}; {@code
 * PAUSED} waits for a person; {@code FAILED} is an automatic abort, {@code ROLLED_BACK} a manual
 * one. In every end state other than SUCCEEDED the stable version has all traffic.
 */
public enum RolloutStatus {
  STARTING,
  PROGRESSING,
  PAUSED,
  SUCCEEDED,
  FAILED,
  ROLLED_BACK;

  public static final Set<RolloutStatus> ACTIVE = EnumSet.of(STARTING, PROGRESSING, PAUSED);

  public boolean isActive() {
    return ACTIVE.contains(this);
  }
}
