package com.cloudflow.edge.web;

import com.cloudflow.common.exception.ResourceNotFoundException;
import com.cloudflow.common.exception.UnauthorizedException;
import com.cloudflow.edge.config.EdgeProperties;
import com.cloudflow.edge.service.EdgeConfigService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Polled by the edge router (Traefik HTTP provider). Authenticated by a shared token, because the
 * router is a machine on the internal network, not a signed-in user.
 */
@RestController
public class EdgeConfigController {

  private final EdgeConfigService configService;
  private final EdgeProperties properties;

  public EdgeConfigController(EdgeConfigService configService, EdgeProperties properties) {
    this.configService = configService;
    this.properties = properties;
  }

  @GetMapping("/api/v1/internal/edge/config")
  public Map<String, Object> config(
      @RequestHeader(name = "X-CloudFlow-Edge-Token", required = false) String header,
      @RequestParam(name = "token", required = false) String query) {
    if (properties.token().isBlank()) {
      throw new ResourceNotFoundException("Edge configuration", "edge");
    }
    String provided = header != null ? header : query;
    if (provided == null
        || !MessageDigest.isEqual(
            provided.getBytes(StandardCharsets.UTF_8),
            properties.token().getBytes(StandardCharsets.UTF_8))) {
      throw new UnauthorizedException("Invalid edge token");
    }
    return configService.traefikConfiguration();
  }
}
