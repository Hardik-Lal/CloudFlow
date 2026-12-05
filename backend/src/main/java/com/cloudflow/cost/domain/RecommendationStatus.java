package com.cloudflow.cost.domain;

/**
 * {@code OPEN} → {@code ACCEPTED} (a person agreed; for previews this cleans it up) → {@code
 * APPLIED} once the allocation changed; or {@code DISMISSED}. {@code RESOLVED}: the condition went
 * away by itself.
 */
public enum RecommendationStatus {
  OPEN,
  ACCEPTED,
  DISMISSED,
  APPLIED,
  RESOLVED
}
