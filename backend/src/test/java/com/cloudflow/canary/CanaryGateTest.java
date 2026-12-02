package com.cloudflow.canary;

import static org.assertj.core.api.Assertions.assertThat;

import com.cloudflow.canary.domain.CanaryPolicy;
import com.cloudflow.canary.service.CanaryGate;
import com.cloudflow.canary.service.CanaryGate.Verdict;
import com.cloudflow.canary.service.CanaryMeasurement;
import org.junit.jupiter.api.Test;

class CanaryGateTest {

  static final CanaryPolicy POLICY = new CanaryPolicy(60, 20, 2.0, 500, 2.0, 80);

  private static CanaryMeasurement m(
      double requests, double errors, Double p95, Double stableP95, Double cpu) {
    return new CanaryMeasurement(60, requests, errors, p95, 200, 0, stableP95, cpu, true, 0);
  }

  @Test
  void promotesAHealthyCanaryAfterTheWindow() {
    var decision = CanaryGate.evaluate(m(100, 0, 40.0, 35.0, 10.0), POLICY, 61, 5);
    assertThat(decision.verdict()).isEqualTo(Verdict.PROMOTE);
    assertThat(decision.reason()).contains("All gates passed");
  }

  @Test
  void waitsUntilTheWindowEnds() {
    assertThat(CanaryGate.evaluate(m(100, 0, 40.0, 35.0, 10.0), POLICY, 30, 5).verdict())
        .isEqualTo(Verdict.WAIT);
  }

  @Test
  void abortsEarlyOnAHighErrorRate() {
    var decision = CanaryGate.evaluate(m(100, 30, 40.0, 35.0, 10.0), POLICY, 10, 5);
    assertThat(decision.verdict()).isEqualTo(Verdict.ABORT);
    assertThat(decision.reason()).contains("30.0%").contains("30 of 100");
  }

  @Test
  void doesNotJudgeErrorsOnTooFewRequests() {
    // 2 of 5 failed, but 5 requests are not evidence: wait, then pause for a person.
    assertThat(CanaryGate.evaluate(m(5, 2, null, null, null), POLICY, 61, 5).verdict())
        .isEqualTo(Verdict.WAIT);
    assertThat(CanaryGate.evaluate(m(5, 2, null, null, null), POLICY, 300, 5).verdict())
        .isEqualTo(Verdict.PAUSE);
  }

  @Test
  void abortsOnSlowOrBusyCanaries() {
    assertThat(CanaryGate.evaluate(m(100, 0, 900.0, 40.0, 10.0), POLICY, 61, 5).verdict())
        .isEqualTo(Verdict.ABORT);
    // 400 ms is under the absolute limit but 4× the stable version's 100 ms.
    assertThat(CanaryGate.evaluate(m(100, 0, 400.0, 100.0, 10.0), POLICY, 61, 5).reason())
        .contains("more than 2.0×");
    assertThat(CanaryGate.evaluate(m(100, 0, 40.0, 35.0, 95.0), POLICY, 61, 5).verdict())
        .isEqualTo(Verdict.ABORT);
  }

  @Test
  void abortsWhenTheCanaryStopsOrRestarts() {
    var stopped = new CanaryMeasurement(60, 0, 0, null, 0, 0, null, null, false, 0);
    var restarted = new CanaryMeasurement(60, 0, 0, null, 0, 0, null, null, true, 2);
    assertThat(CanaryGate.evaluate(stopped, POLICY, 1, 5).verdict()).isEqualTo(Verdict.ABORT);
    assertThat(CanaryGate.evaluate(restarted, POLICY, 1, 5).reason()).contains("restarted 2");
  }
}
