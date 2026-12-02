package com.cloudflow.autoscaling.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Replica bounds (1–20) and utilization targets (10–95 %; memory is optional). */
public record UpdateAutoscalingRequest(
    @Min(1) @Max(20) int minReplicas,
    @Min(1) @Max(20) int maxReplicas,
    @Min(10) @Max(95) int cpuTargetPercent,
    @Min(10) @Max(95) Integer memoryTargetPercent) {}
