package com.cloudflow.cost.service;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Recalculates estimates and recommendations of every running project periodically. */
@Component
public class CostScheduler {

  private static final Logger log = LoggerFactory.getLogger(CostScheduler.class);

  private final CostService costs;

  public CostScheduler(CostService costs) {
    this.costs = costs;
  }

  @Scheduled(
      fixedDelayString = "${cloudflow.cost.recalculate-interval:1h}",
      initialDelayString = "${cloudflow.cost.initial-delay:2m}")
  public void recalculateAll() {
    for (UUID projectId : costs.projectsToCalculate()) {
      try {
        costs.recalculate(projectId);
      } catch (RuntimeException e) {
        log.warn("Cost calculation failed for project {}", projectId, e);
      }
    }
  }
}
