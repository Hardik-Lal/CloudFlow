package com.cloudflow.cost;

import static org.assertj.core.api.Assertions.assertThat;

import com.cloudflow.cost.domain.CostCalculation;
import com.cloudflow.cost.domain.CostCalculation.Allocation;
import com.cloudflow.cost.domain.CostCalculation.Line;
import com.cloudflow.cost.domain.PricingRate;
import com.cloudflow.cost.domain.RecommendationType;
import com.cloudflow.cost.domain.ResourceType;
import com.cloudflow.cost.service.RecommendationRules;
import com.cloudflow.cost.service.RecommendationRules.Finding;
import com.cloudflow.cost.service.Usage;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The cost model against a dataset worked out by hand (AWS us-east-1 seed rates). */
class CostCalculationTest {

  static final PricingRate CPU =
      new PricingRate(ResourceType.CPU, "vCPU-hour", "USD", new BigDecimal("0.04048"), "test");
  static final PricingRate MEMORY =
      new PricingRate(ResourceType.MEMORY, "GB-hour", "USD", new BigDecimal("0.004445"), "test");
  static final PricingRate STORAGE =
      new PricingRate(ResourceType.STORAGE, "GB-month", "USD", new BigDecimal("0.08"), "test");

  @Test
  void pricesReservedCapacityPerMonth() {
    // 2 replicas × (1 vCPU, 2 GB) + 10 GB storage, 730 h:
    //   CPU     1 × 2 × 0.04048 × 730  = 59.1008
    //   Memory  2 × 2 × 0.004445 × 730 = 12.9794
    //   Storage 10 × 0.08              =  0.8000
    List<Line> lines =
        CostCalculation.monthly(
            new Allocation(BigDecimal.ONE, new BigDecimal("2"), BigDecimal.TEN, 2),
            CPU,
            MEMORY,
            STORAGE,
            730);

    assertThat(lines)
        .extracting(Line::resourceType, Line::quantity, Line::monthlyCost)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                ResourceType.CPU, new BigDecimal("2.0000"), new BigDecimal("59.1008")),
            org.assertj.core.groups.Tuple.tuple(
                ResourceType.MEMORY, new BigDecimal("4.0000"), new BigDecimal("12.9794")),
            org.assertj.core.groups.Tuple.tuple(
                ResourceType.STORAGE, new BigDecimal("10.0000"), new BigDecimal("0.8000")));
    assertThat(lines.stream().map(Line::monthlyCost).reduce(BigDecimal.ZERO, BigDecimal::add))
        .isEqualByComparingTo("72.8802");
  }

  @Test
  void convertsMegabytesToGigabytes() {
    assertThat(CostCalculation.mbToGb(512)).isEqualByComparingTo("0.5");
    assertThat(CostCalculation.mbToGb(256)).isEqualByComparingTo("0.25");
  }

  private static Usage usage(double hours, double cpuP95, double cpuMax, double memP95Mb) {
    double mb = 1024 * 1024;
    return new Usage(
        Instant.EPOCH,
        Instant.EPOCH,
        hours,
        (long) (hours * 240),
        cpuP95 / 2,
        cpuP95,
        cpuMax,
        memP95Mb * mb / 2,
        memP95Mb * mb,
        memP95Mb * mb * 1.2,
        null);
  }

  @Test
  void suggestsLowerCpuWithASavingsRangeFromEvidence() {
    // 1 vCPU limit, P95 5 % of a core, peak 8 %: high end sizes 2 × P95 = 0.10 vCPU,
    // low end 1.5 × peak = 0.12 → 0.15 vCPU. Savings (1 − 0.10) × 0.04048 × 730 = 26.5954 and
    // (1 − 0.15) × 0.04048 × 730 = 25.1178.
    Optional<Finding> finding =
        RecommendationRules.cpu(
            "Staging", BigDecimal.ONE, 1, usage(48, 5, 8, 100), 24, 20, CPU, 730);

    assertThat(finding).isPresent();
    assertThat(finding.get().type()).isEqualTo(RecommendationType.CPU_RIGHTSIZE);
    assertThat(finding.get().savingsHigh()).isEqualByComparingTo("26.5954");
    assertThat(finding.get().savingsLow()).isEqualByComparingTo("25.1178");
    assertThat(finding.get().evidence())
        .containsEntry("suggestedVcpu", new BigDecimal("0.10"))
        .containsEntry("observedHours", 48.0);
  }

  @Test
  void needsEnoughHistoryAndLowUsage() {
    assertThat(
            RecommendationRules.cpu(
                "Staging", BigDecimal.ONE, 1, usage(3, 5, 8, 100), 24, 20, CPU, 730))
        .isEmpty();
    assertThat(
            RecommendationRules.cpu(
                "Staging", BigDecimal.ONE, 1, usage(48, 60, 90, 100), 24, 20, CPU, 730))
        .isEmpty();
    assertThat(
            RecommendationRules.cpu(
                "Staging",
                BigDecimal.ONE,
                1,
                Usage.missing(Instant.EPOCH, Instant.EPOCH, "Prometheus down"),
                24,
                20,
                CPU,
                730))
        .isEmpty();
  }

  @Test
  void suggestsLowerMemoryWithAGuardrail() {
    // 1024 MB limit, P95 100 MB: 1.5 × 100 = 150 → 192 MB; peak 120 MB × 1.3 = 156 → 192 MB.
    Optional<Finding> finding =
        RecommendationRules.memory("Staging", 1024, 1, usage(48, 5, 8, 100), 24, 25, MEMORY, 730);

    assertThat(finding).isPresent();
    assertThat(finding.get().evidence()).containsEntry("suggestedMb", 192).containsKey("guardrail");
    // (1024 − 192) MB = 0.8125 GB × 0.004445 × 730 = 2.6364
    assertThat(finding.get().savingsHigh()).isEqualByComparingTo("2.6364");
  }
}
