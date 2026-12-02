package com.cloudflow.autoscaling.web;

import com.cloudflow.autoscaling.dto.AutoscalingResponse;
import com.cloudflow.autoscaling.dto.ScalingEventResponse;
import com.cloudflow.autoscaling.dto.UpdateAutoscalingRequest;
import com.cloudflow.autoscaling.service.AutoscalingService;
import com.cloudflow.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class AutoscalingController {

  private final AutoscalingService autoscaling;

  public AutoscalingController(AutoscalingService autoscaling) {
    this.autoscaling = autoscaling;
  }

  @GetMapping("/projects/{projectId}/autoscaling")
  public List<AutoscalingResponse> listForProject(
      @PathVariable UUID projectId, @AuthenticationPrincipal AuthenticatedUser user) {
    return autoscaling.listForProject(projectId, user.id());
  }

  @GetMapping("/environments/{environmentId}/autoscaling")
  public AutoscalingResponse get(
      @PathVariable UUID environmentId, @AuthenticationPrincipal AuthenticatedUser user) {
    return autoscaling.get(environmentId, user.id());
  }

  @PutMapping("/environments/{environmentId}/autoscaling")
  public AutoscalingResponse update(
      @PathVariable UUID environmentId,
      @Valid @RequestBody UpdateAutoscalingRequest request,
      @AuthenticationPrincipal AuthenticatedUser user) {
    return autoscaling.update(environmentId, user.id(), request);
  }

  @DeleteMapping("/environments/{environmentId}/autoscaling")
  public AutoscalingResponse disable(
      @PathVariable UUID environmentId, @AuthenticationPrincipal AuthenticatedUser user) {
    return autoscaling.disable(environmentId, user.id());
  }

  @GetMapping("/environments/{environmentId}/autoscaling/events")
  public List<ScalingEventResponse> events(
      @PathVariable UUID environmentId, @AuthenticationPrincipal AuthenticatedUser user) {
    return autoscaling.events(environmentId, user.id());
  }
}
