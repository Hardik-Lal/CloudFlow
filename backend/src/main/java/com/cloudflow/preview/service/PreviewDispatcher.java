package com.cloudflow.preview.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Runs preview jobs in the background after commit, so webhooks answer GitHub immediately. */
@Component
public class PreviewDispatcher {

  private static final Logger log = LoggerFactory.getLogger(PreviewDispatcher.class);

  private final TaskExecutor executor;
  private final PreviewRunner runner;
  private final PreviewCleaner cleaner;
  private final PreviewStateService state;

  public PreviewDispatcher(
      @Qualifier("previewTaskExecutor") TaskExecutor executor,
      PreviewRunner runner,
      PreviewCleaner cleaner,
      PreviewStateService state) {
    this.executor = executor;
    this.runner = runner;
    this.cleaner = cleaner;
    this.state = state;
  }

  @TransactionalEventListener(fallbackExecution = true)
  public void onJob(PreviewJobEvent event) {
    try {
      executor.execute(
          () -> {
            if (event.kind() == PreviewJobEvent.Kind.BUILD) {
              runner.run(event.previewId());
            } else {
              cleaner.cleanup(event.previewId());
            }
          });
    } catch (TaskRejectedException e) {
      log.warn("Preview queue is full; rejecting {}", event.previewId());
      if (event.kind() == PreviewJobEvent.Kind.BUILD) {
        state.fail(event.previewId(), null, "The preview queue is full; redeploy shortly", "");
      }
    }
  }
}
