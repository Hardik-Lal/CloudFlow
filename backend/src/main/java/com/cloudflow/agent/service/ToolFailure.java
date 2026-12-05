package com.cloudflow.agent.service;

/** A tool could not run for a reason the user should read (nothing to restart, no logs, ...). */
public class ToolFailure extends RuntimeException {

  public ToolFailure(String message) {
    super(message);
  }
}
