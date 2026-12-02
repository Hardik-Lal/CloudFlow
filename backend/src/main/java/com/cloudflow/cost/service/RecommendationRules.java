package com.cloudflow.cost.service;

import com.cloudflow.cost.domain.CostCalculation;
import com.cloudflow.cost.domain.PricingRate;
import com.cloudflow.cost.domain.RecommendationType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Rule-based recommendations: each rule needs a long enough observation window and records the
 * numbers it used. Savings are a range: the high end sizes for P95 usage with 2× headroom, the low
 * end sizes for the peak with 1.5× headroom.
 */
public final class RecommendationRules {

  static final BigDecimal MIN_VCPU = new BigDecimal("0.10");
  static final BigDecimal CPU_STEP = new BigDecimal("0.05");
  static final int MIN_MEMORY_MB = 128;
  static final int MEMORY_STEP_MB = 64;

  private RecommendationRules() {}

  /** A recommendation the rules produced (not yet saved). */
  public record Finding(
      RecommendationType type,
      String title,
      String summary,
      Map<String, Object> evidence,
      BigDecimal savingsLow,
      BigDecimal savingsHigh) {}

  public static Optional<Finding> cpu(
      String environmentLabel,
      BigDecimal allocatedVcpu,
      int replicas,
      Usage usage,
      int minObservationHours,
      int lowPercent,
      PricingRate cpuRate,
      int hoursPerMonth) {
    if (!usage.available()
        || usage.cpuP95Percent() == null
        || usage.cpuMaxPercent() == null
        || usage.observedHours() < minObservationHours) {
      return Optional.empty();
    }
    double allocatedPercent = allocatedVcpu.doubleValue() * 100;
    double p95ShareOfLimit = usage.cpuP95Percent() / allocatedPercent * 100;
    if (p95ShareOfLimit >= lowPercent) {
      return Optional.empty();
    }
    BigDecimal suggestedHigh = roundUp(usage.cpuP95Percent() / 100 * 2, CPU_STEP).max(MIN_VCPU);
    BigDecimal suggestedLow = roundUp(usage.cpuMaxPercent() / 100 * 1.5, CPU_STEP).max(MIN_VCPU);
    BigDecimal conservative = suggestedLow.max(suggestedHigh);
    if (suggestedHigh.compareTo(allocatedVcpu) >= 0) {
      return Optional.empty();
    }
    BigDecimal savingsHigh =
        CostCalculation.cpuMonthly(
            allocatedVcpu.subtract(suggestedHigh), replicas, cpuRate, hoursPerMonth);
    BigDecimal savingsLow =
        CostCalculation.cpuMonthly(
            allocatedVcpu.subtract(conservative).max(BigDecimal.ZERO),
            replicas,
            cpuRate,
            hoursPerMonth);
    Map<String, Object> evidence = new LinkedHashMap<>(usage.toMap());
    evidence.put("allocatedVcpu", allocatedVcpu);
    evidence.put("replicas", replicas);
    evidence.put("p95PercentOfAllocation", Usage.round(p95ShareOfLimit));
    evidence.put("thresholdPercentOfAllocation", lowPercent);
    evidence.put("suggestedVcpu", suggestedHigh);
    evidence.put("conservativeVcpu", conservative);
    evidence.put("rate", cpuRate.getRate() + " " + cpuRate.getCurrency() + "/" + cpuRate.getUnit());
    evidence.put("formula", "savings = (allocated − suggested) vCPU × replicas × rate × hours");
    return Optional.of(
        new Finding(
            RecommendationType.CPU_RIGHTSIZE,
            "Lower the CPU limit of " + environmentLabel,
            String.format(
                Locale.ROOT,
                "Over %.1f h, P95 CPU was %.1f%% of the %s vCPU limit (below %d%%). A limit of %s"
                    + "–%s vCPU still leaves headroom above the observed peak of %.2f vCPU.",
                usage.observedHours(),
                p95ShareOfLimit,
                allocatedVcpu.stripTrailingZeros().toPlainString(),
                lowPercent,
                suggestedHigh.toPlainString(),
                conservative.toPlainString(),
                usage.cpuMaxPercent() / 100),
            evidence,
            savingsLow,
            savingsHigh));
  }

  public static Optional<Finding> memory(
      String environmentLabel,
      int allocatedMb,
      int replicas,
      Usage usage,
      int minObservationHours,
      int lowPercent,
      PricingRate memoryRate,
      int hoursPerMonth) {
    if (!usage.available()
        || usage.memoryP95Bytes() == null
        || usage.memoryMaxBytes() == null
        || usage.observedHours() < minObservationHours) {
      return Optional.empty();
    }
    double p95Mb = usage.memoryP95Bytes() / 1024 / 1024;
    double maxMb = usage.memoryMaxBytes() / 1024 / 1024;
    double share = p95Mb / allocatedMb * 100;
    if (share >= lowPercent) {
      return Optional.empty();
    }
    int suggestedHigh = Math.max(MIN_MEMORY_MB, roundUpMb(p95Mb * 1.5));
    int conservative = Math.max(suggestedHigh, Math.max(MIN_MEMORY_MB, roundUpMb(maxMb * 1.3)));
    if (suggestedHigh >= allocatedMb) {
      return Optional.empty();
    }
    BigDecimal savingsHigh =
        CostCalculation.memoryMonthly(
            CostCalculation.mbToGb(allocatedMb - suggestedHigh),
            replicas,
            memoryRate,
            hoursPerMonth);
    BigDecimal savingsLow =
        CostCalculation.memoryMonthly(
            CostCalculation.mbToGb(Math.max(0, allocatedMb - conservative)),
            replicas,
            memoryRate,
            hoursPerMonth);
    Map<String, Object> evidence = new LinkedHashMap<>(usage.toMap());
    evidence.put("allocatedMb", allocatedMb);
    evidence.put("replicas", replicas);
    evidence.put("p95PercentOfAllocation", Usage.round(share));
    evidence.put("thresholdPercentOfAllocation", lowPercent);
    evidence.put("suggestedMb", suggestedHigh);
    evidence.put("conservativeMb", conservative);
    evidence.put(
        "rate", memoryRate.getRate() + " " + memoryRate.getCurrency() + "/" + memoryRate.getUnit());
    evidence.put("formula", "savings = (allocated − suggested) GB × replicas × rate × hours");
    evidence.put("guardrail", "Check for out-of-memory restarts before lowering memory");
    return Optional.of(
        new Finding(
            RecommendationType.MEMORY_RIGHTSIZE,
            "Lower the memory limit of " + environmentLabel,
            String.format(
                Locale.ROOT,
                "Over %.1f h, P95 memory was %.0f MB, %.1f%% of the %d MB limit (below %d%%);"
                    + " the peak was %.0f MB. A limit of %d–%d MB keeps headroom.",
                usage.observedHours(),
                p95Mb,
                share,
                allocatedMb,
                lowPercent,
                maxMb,
                suggestedHigh,
                conservative),
            evidence,
            savingsLow,
            savingsHigh));
  }

  static BigDecimal roundUp(double value, BigDecimal step) {
    return BigDecimal.valueOf(value)
        .divide(step, 0, RoundingMode.CEILING)
        .multiply(step)
        .setScale(2, RoundingMode.HALF_UP);
  }

  static int roundUpMb(double megabytes) {
    return (int) Math.ceil(megabytes / MEMORY_STEP_MB) * MEMORY_STEP_MB;
  }
}
