package com.cloudflow.preview.service;

import java.util.UUID;

/** Asks for a preview build or cleanup once the requesting transaction has committed. */
public record PreviewJobEvent(UUID previewId, Kind kind) {

  public enum Kind {
    BUILD,
    CLEANUP
  }
}
