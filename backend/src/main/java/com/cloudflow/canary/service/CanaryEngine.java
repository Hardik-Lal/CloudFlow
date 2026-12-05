package com.cloudflow.canary.service;

import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.RolloutStatus;
import com.cloudflow.canary.repository.CanaryRolloutRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Evaluates every unfinished rollout on a fixed interval. */
@Component
public class CanaryEngine {

  private static final Logger log = LoggerFactory.getLogger(CanaryEngine.class);

  private final CanaryRolloutRepository rollouts;
  private final CanaryStepper stepper;

  public CanaryEngine(CanaryRolloutRepository rollouts, CanaryStepper stepper) {
    this.rollouts = rollouts;
    this.stepper = stepper;
  }

  @Scheduled(
      fixedDelayString = "${cloudflow.canary.evaluation-interval:5s}",
      initialDelayString = "${cloudflow.canary.initial-delay:15s}")
  public void evaluateAll() {
    for (CanaryRollout rollout : rollouts.findAllByStatusIn(RolloutStatus.ACTIVE)) {
      try {
        stepper.step(rollout.getId());
      } catch (RuntimeException e) {
        log.warn("Evaluating canary rollout {} failed", rollout.getId(), e);
      }
    }
  }
}
