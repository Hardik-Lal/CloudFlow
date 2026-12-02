package com.cloudflow.edge.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The CloudFlow edge router (Traefik): one stable URL per environment and preview, weighted traffic
 * splitting for canary rollouts, and per-version request metrics for the canary gates.
 *
 * @param enabled whether an edge router is deployed; without it canary rollouts are unavailable
 * @param token shared secret the router sends when it polls its configuration; empty refuses polls
 * @param domain host name suffix of routed URLs ({@code *.localhost} resolves to this machine)
 * @param publicPort port the router is published on
 * @param internalUrl how the backend reaches the router (synthetic canary traffic)
 * @param entryPoint the router's entry point name for application traffic
 * @param apiUrl the router's internal API, used to confirm that a weight change was applied
 */
@Validated
@ConfigurationProperties("cloudflow.edge")
public record EdgeProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("") String token,
    @DefaultValue("localhost") @NotBlank String domain,
    @DefaultValue("8088") @Min(1) @Max(65535) int publicPort,
    @DefaultValue("http://edge:8088") @NotBlank String internalUrl,
    @DefaultValue("web") @NotBlank String entryPoint,
    @DefaultValue("http://edge:8080") @NotBlank String apiUrl) {

  /** Public URL of a routed host name. */
  public String url(String host) {
    return "http://" + host + (publicPort == 80 ? "" : ":" + publicPort);
  }
}
