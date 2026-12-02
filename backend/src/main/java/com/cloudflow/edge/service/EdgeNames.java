package com.cloudflow.edge.service;

import com.cloudflow.environment.domain.EnvironmentType;
import java.util.Locale;
import java.util.UUID;

/** Host and service names used on the edge router; also the labels of its request metrics. */
public final class EdgeNames {

  public static final String ROUTE_HEADER = "X-CloudFlow-Route";

  private EdgeNames() {}

  public static String environmentRoute(UUID environmentId) {
    return "env-" + environmentId;
  }

  public static String stableService(UUID environmentId) {
    return environmentRoute(environmentId) + "-stable";
  }

  public static String canaryService(UUID environmentId) {
    return environmentRoute(environmentId) + "-canary";
  }

  public static String previewRoute(UUID previewId) {
    return "preview-" + previewId;
  }

  /** e.g. {@code shop-staging.localhost}. */
  public static String environmentHost(String projectSlug, EnvironmentType type, String domain) {
    return projectSlug + "-" + type.name().toLowerCase(Locale.ROOT) + "." + domain;
  }

  /** e.g. {@code pr-12-shop.localhost}. */
  public static String previewHost(int pullRequestNumber, String projectSlug, String domain) {
    return "pr-" + pullRequestNumber + "-" + projectSlug + "." + domain;
  }

  /** Name of a service in the router's Prometheus metrics ({@code service} label). */
  public static String metricLabel(String service) {
    return service + "@http";
  }
}
