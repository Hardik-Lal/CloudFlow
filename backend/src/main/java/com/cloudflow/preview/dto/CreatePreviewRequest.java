package com.cloudflow.preview.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record CreatePreviewRequest(@Min(1) @Max(10_000_000) int pullRequestNumber) {}
