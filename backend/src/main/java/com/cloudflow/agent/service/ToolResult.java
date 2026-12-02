package com.cloudflow.agent.service;

import java.util.Map;
import java.util.UUID;

/**
 * What a tool produced.
 *
 * @param summary a human-readable sentence or two
 * @param data structured details for the UI (strings, numbers, booleans, lists and maps only)
 * @param deploymentId the deployment the tool started, if any
 */
public record ToolResult(String summary, Map<String, Object> data, UUID deploymentId) {

  public static ToolResult of(String summary, Map<String, Object> data) {
    return new ToolResult(summary, data, null);
  }
}
