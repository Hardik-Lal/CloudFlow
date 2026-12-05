package com.cloudflow.edge.service;

import com.cloudflow.edge.config.EdgeProperties;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Builds the edge router's dynamic configuration (Traefik HTTP provider format) from the routes
 * every module contributes. The router polls it every few seconds, so a change of canary weight
 * takes effect without restarting anything.
 */
@Service
public class EdgeConfigService {

  private final List<EdgeRouteContributor> contributors;
  private final EdgeProperties properties;

  public EdgeConfigService(List<EdgeRouteContributor> contributors, EdgeProperties properties) {
    this.contributors = contributors;
    this.properties = properties;
  }

  public List<EdgeRoute> routes() {
    return contributors.stream().flatMap(contributor -> contributor.routes().stream()).toList();
  }

  /** The Traefik dynamic configuration as a JSON-ready map. */
  public Map<String, Object> traefikConfiguration() {
    Map<String, Object> routers = new LinkedHashMap<>();
    Map<String, Object> services = new LinkedHashMap<>();
    Set<String> hosts = new HashSet<>();
    for (EdgeRoute route : routes()) {
      if (route.backends().isEmpty() || !hosts.add(route.host())) {
        continue; // the first route for a host name wins
      }
      routers.put(
          route.key(),
          Map.of(
              "rule",
              "Host(`"
                  + route.host()
                  + "`) || Header(`"
                  + EdgeNames.ROUTE_HEADER
                  + "`, `"
                  + route.key()
                  + "`)",
              "service",
              route.key(),
              "entryPoints",
              List.of(properties.entryPoint())));
      services.put(
          route.key(),
          Map.of(
              "weighted",
              Map.of(
                  "services",
                  route.backends().stream()
                      .map(
                          backend ->
                              Map.<String, Object>of(
                                  "name", backend.service(), "weight", backend.weight()))
                      .toList())));
      for (EdgeRoute.Backend backend : route.backends()) {
        services.put(
            backend.service(),
            Map.of(
                "loadBalancer",
                Map.of("servers", List.of(Map.of("url", backend.url())), "passHostHeader", true)));
      }
    }
    Map<String, Object> http = new LinkedHashMap<>();
    if (!routers.isEmpty()) {
      http.put("routers", routers);
      http.put("services", services);
    }
    return http.isEmpty() ? Map.of() : Map.of("http", http);
  }
}
