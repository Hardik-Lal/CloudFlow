package com.cloudflow.autoscaling.domain;

/**
 * Whether the policy is in effect in the cluster: {@code APPLIED}; {@code WAITING} for a running
 * Kubernetes deployment; {@code ERROR} (see the last error); {@code DISABLED} by a user.
 */
public enum SyncStatus {
  PENDING,
  APPLIED,
  WAITING,
  ERROR,
  DISABLED
}
