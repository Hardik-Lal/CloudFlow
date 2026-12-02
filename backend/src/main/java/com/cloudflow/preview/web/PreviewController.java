package com.cloudflow.preview.web;

import com.cloudflow.common.security.AuthenticatedUser;
import com.cloudflow.preview.dto.CreatePreviewRequest;
import com.cloudflow.preview.dto.PreviewResponse;
import com.cloudflow.preview.service.PreviewService;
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
public class PreviewController {

  private final PreviewService previews;

  public PreviewController(PreviewService previews) {
    this.previews = previews;
  }

  @GetMapping("/projects/{projectId}/previews")
  public List<PreviewResponse> list(
      @PathVariable UUID projectId, @AuthenticationPrincipal AuthenticatedUser user) {
    return previews.list(projectId, user.id());
  }

  @PostMapping("/projects/{projectId}/previews")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public PreviewResponse create(
      @PathVariable UUID projectId,
      @Valid @RequestBody CreatePreviewRequest request,
      @AuthenticationPrincipal AuthenticatedUser user) {
    return previews.create(projectId, user.id(), request.pullRequestNumber());
  }

  @GetMapping("/previews/{previewId}")
  public PreviewResponse get(
      @PathVariable UUID previewId, @AuthenticationPrincipal AuthenticatedUser user) {
    return previews.get(previewId, user.id());
  }

  @PostMapping("/previews/{previewId}/redeploy")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public PreviewResponse redeploy(
      @PathVariable UUID previewId, @AuthenticationPrincipal AuthenticatedUser user) {
    return previews.redeploy(previewId, user.id());
  }

  @PostMapping("/previews/{previewId}/cleanup")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public PreviewResponse cleanup(
      @PathVariable UUID previewId, @AuthenticationPrincipal AuthenticatedUser user) {
    return previews.cleanup(previewId, user.id());
  }
}
