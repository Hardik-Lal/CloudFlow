package com.cloudflow.preview.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * {@code QUEUED → BUILDING → DEPLOYING → READY}, or {@code FAILED}; removal goes through {@code
 * CLEANING} to {@code DELETED}. A new commit sends a READY or FAILED preview back to QUEUED.
 */
public enum PreviewStatus {
  QUEUED,
  BUILDING,
  DEPLOYING,
  READY,
  FAILED,
  CLEANING,
  DELETED;

  public static final Set<PreviewStatus> WORKING = EnumSet.of(QUEUED, BUILDING, DEPLOYING);

  /** Counts against the per-project limit and can hold cluster resources. */
  public boolean isLive() {
    return this != DELETED;
  }
}
