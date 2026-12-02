package com.cloudflow.canary.web;

import com.cloudflow.canary.dto.CanaryRolloutResponse;
import com.cloudflow.canary.dto.StartCanaryRequest;
import com.cloudflow.canary.service.CanaryService;
import com.cloudflow.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CanaryController {

  private final CanaryService canaries;

  public CanaryController(CanaryService canaries) {
    this.canaries = canaries;
  }

  @PostMapping("/environments/{environmentId}/canary-rollouts")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public CanaryRolloutResponse start(
      @PathVariable UUID environmentId,
      @Valid @RequestBody StartCanaryRequest request,
      @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.start(environmentId, user.id(), request);
  }

  @GetMapping("/environments/{environmentId}/canary-rollouts")
  public List<CanaryRolloutResponse> listForEnvironment(
      @PathVariable UUID environmentId, @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.listForEnvironment(environmentId, user.id());
  }

  @GetMapping("/projects/{projectId}/canary-rollouts")
  public List<CanaryRolloutResponse> listForProject(
      @PathVariable UUID projectId, @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.listForProject(projectId, user.id());
  }

  @GetMapping("/canary-rollouts/{rolloutId}")
  public CanaryRolloutResponse get(
      @PathVariable UUID rolloutId, @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.get(rolloutId, user.id());
  }

  @PostMapping("/canary-rollouts/{rolloutId}/pause")
  public CanaryRolloutResponse pause(
      @PathVariable UUID rolloutId, @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.pause(rolloutId, user.id());
  }

  @PostMapping("/canary-rollouts/{rolloutId}/resume")
  public CanaryRolloutResponse resume(
      @PathVariable UUID rolloutId, @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.resume(rolloutId, user.id());
  }

  @PostMapping("/canary-rollouts/{rolloutId}/rollback")
  public CanaryRolloutResponse rollback(
      @PathVariable UUID rolloutId, @AuthenticationPrincipal AuthenticatedUser user) {
    return canaries.rollback(rolloutId, user.id());
  }
}
