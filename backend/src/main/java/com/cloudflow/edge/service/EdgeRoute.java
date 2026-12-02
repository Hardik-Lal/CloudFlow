package com.cloudflow.edge.service;

import java.util.List;

/**
 * One routed host: requests for {@code host} (or carrying the {@code X-CloudFlow-Route: key}
 * header) are spread over the backends by weight.
 *
 * @param key unique, stable route name; also the Traefik router and parent service name
 */
public record EdgeRoute(String key, String host, List<Backend> backends) {

  /**
   * @param service Traefik service name; request metrics are labelled with it
   * @param url base URL the router forwards to
   * @param weight relative share of the traffic (0 keeps the service defined but unused)
   */
  public record Backend(String service, String url, int weight) {}
}
