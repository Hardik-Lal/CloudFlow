package com.cloudflow.edge.service;

import java.util.Map;
import java.util.Optional;

/** Reads what the edge router has actually loaded (to verify routing changes). */
public interface EdgeRouterClient {

  /**
   * Weights of the services behind a route, by service name, as the router currently applies them;
   * empty if the router does not know the route (yet) or cannot be reached.
   */
  Optional<Map<String, Integer>> appliedWeights(String routeKey);
}
