package com.cloudflow.edge.service;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

/** Supplies the canary share of an environment's traffic while a rollout is running. */
public interface TrafficSplitProvider {

  Optional<TrafficSplit> splitFor(UUID environmentId);

  /**
   * @param canaryUrl where the canary version is reachable
   * @param canaryWeight percentage of requests sent to the canary (0–100)
   */
  record TrafficSplit(URI canaryUrl, int canaryWeight) {}
}
