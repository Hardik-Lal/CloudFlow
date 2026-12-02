package com.cloudflow.cost.web;

import com.cloudflow.common.security.AuthenticatedUser;
import com.cloudflow.cost.dto.CostDtos.OrganizationCostSummary;
import com.cloudflow.cost.dto.CostDtos.ProjectCostResponse;
import com.cloudflow.cost.dto.CostDtos.RecommendationResponse;
import com.cloudflow.cost.dto.CostDtos.ReviewRequest;
import com.cloudflow.cost.service.CostService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CostController {

  private final CostService costs;

  public CostController(CostService costs) {
    this.costs = costs;
  }

  @GetMapping("/organizations/{organizationId}/costs/summary")
  public OrganizationCostSummary organization(
      @PathVariable UUID organizationId, @AuthenticationPrincipal AuthenticatedUser user) {
    return costs.organization(organizationId, user.id());
  }

  @GetMapping("/projects/{projectId}/costs")
  public ProjectCostResponse project(
      @PathVariable UUID projectId, @AuthenticationPrincipal AuthenticatedUser user) {
    return costs.project(projectId, user.id());
  }

  @PostMapping("/projects/{projectId}/costs/recalculate")
  public ProjectCostResponse recalculate(
      @PathVariable UUID projectId, @AuthenticationPrincipal AuthenticatedUser user) {
    return costs.recalculate(projectId, user.id());
  }

  @GetMapping("/projects/{projectId}/cost-recommendations")
  public List<RecommendationResponse> recommendations(
      @PathVariable UUID projectId, @AuthenticationPrincipal AuthenticatedUser user) {
    return costs.recommendations(projectId, user.id());
  }

  @PostMapping("/cost-recommendations/{recommendationId}/review")
  public RecommendationResponse review(
      @PathVariable UUID recommendationId,
      @Valid @RequestBody ReviewRequest request,
      @AuthenticationPrincipal AuthenticatedUser user) {
    return costs.review(recommendationId, user.id(), request);
  }

  @PostMapping("/cost-recommendations/{recommendationId}/explain")
  public RecommendationResponse explain(
      @PathVariable UUID recommendationId, @AuthenticationPrincipal AuthenticatedUser user) {
    return costs.explain(recommendationId, user.id());
  }
}
