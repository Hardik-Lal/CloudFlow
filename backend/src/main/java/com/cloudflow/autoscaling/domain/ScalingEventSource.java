package com.cloudflow.autoscaling.domain;

/** {@code HPA}: Kubernetes changed replicas; {@code POLICY}: a user changed the policy. */
public enum ScalingEventSource {
  HPA,
  POLICY,
  SYSTEM
}
