package com.cloudflow.cost.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * The cost model, as plain arithmetic so it can be checked by hand:
 *
 * <ul>
 *   <li>CPU: vCPU × replicas × (USD per vCPU-hour) × billable hours
 *   <li>Memory: GB × replicas × (USD per GB-hour) × billable hours
 *   <li>Storage: GB × (USD per GB-month) — priced per month, not per hour
 * </ul>
 *
 * Quantities are the allocated capacity (limits), not the measured usage: providers bill what is
 * reserved. Usage only feeds the recommendations.
 */
public final class CostCalculation {

  private static final int SCALE = 4;

  private CostCalculation() {}

  /** One priced resource of a workload. */
  public record Line(
      ResourceType resourceType,
      BigDecimal quantity,
      String unit,
      BigDecimal billableHours,
      BigDecimal rate,
      BigDecimal monthlyCost,
      String currency) {}

  /** What a workload reserves. */
  public record Allocation(
      BigDecimal vcpu, BigDecimal memoryGb, BigDecimal storageGb, int replicas) {}

  public static List<Line> monthly(
      Allocation allocation,
      PricingRate cpuRate,
      PricingRate memoryRate,
      PricingRate storageRate,
      int hoursPerMonth) {
    BigDecimal hours = BigDecimal.valueOf(hoursPerMonth);
    BigDecimal replicas = BigDecimal.valueOf(allocation.replicas());
    BigDecimal vcpu = allocation.vcpu().multiply(replicas);
    BigDecimal memory = allocation.memoryGb().multiply(replicas);
    return List.of(
        new Line(
            ResourceType.CPU,
            scale(vcpu),
            "vCPU",
            hours,
            cpuRate.getRate(),
            scale(vcpu.multiply(cpuRate.getRate()).multiply(hours)),
            cpuRate.getCurrency()),
        new Line(
            ResourceType.MEMORY,
            scale(memory),
            "GB",
            hours,
            memoryRate.getRate(),
            scale(memory.multiply(memoryRate.getRate()).multiply(hours)),
            memoryRate.getCurrency()),
        new Line(
            ResourceType.STORAGE,
            scale(allocation.storageGb()),
            "GB-month",
            hours,
            storageRate.getRate(),
            scale(allocation.storageGb().multiply(storageRate.getRate())),
            storageRate.getCurrency()));
  }

  /** Monthly cost of {@code vcpu} cores on {@code replicas} replicas. */
  public static BigDecimal cpuMonthly(
      BigDecimal vcpu, int replicas, PricingRate cpuRate, int hoursPerMonth) {
    return scale(
        vcpu.multiply(BigDecimal.valueOf(replicas))
            .multiply(cpuRate.getRate())
            .multiply(BigDecimal.valueOf(hoursPerMonth)));
  }

  /** Monthly cost of {@code memoryGb} on {@code replicas} replicas. */
  public static BigDecimal memoryMonthly(
      BigDecimal memoryGb, int replicas, PricingRate memoryRate, int hoursPerMonth) {
    return scale(
        memoryGb
            .multiply(BigDecimal.valueOf(replicas))
            .multiply(memoryRate.getRate())
            .multiply(BigDecimal.valueOf(hoursPerMonth)));
  }

  public static BigDecimal mbToGb(int megabytes) {
    return BigDecimal.valueOf(megabytes).divide(BigDecimal.valueOf(1024), 6, RoundingMode.HALF_UP);
  }

  static BigDecimal scale(BigDecimal value) {
    return value.setScale(SCALE, RoundingMode.HALF_UP);
  }
}
