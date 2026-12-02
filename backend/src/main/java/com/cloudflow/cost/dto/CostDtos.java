package com.cloudflow.cost.dto;

import com.cloudflow.cost.domain.CostRecommendation;
import com.cloudflow.cost.domain.PricingRate;
import com.cloudflow.cost.domain.RecommendationStatus;
import com.cloudflow.cost.domain.RecommendationType;
import com.cloudflow.cost.domain.ResourceType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** API shapes of the cost optimization module. All amounts are modeled estimates. */
public final class CostDtos {

  private CostDtos() {}

  public record RateResponse(
      UUID id,
      String provider,
      String region,
      ResourceType resourceType,
      String unit,
      String currency,
      BigDecimal rate,
      LocalDate effectiveFrom,
      String source) {
    public static RateResponse from(PricingRate rate) {
      return new RateResponse(
          rate.getId(),
          rate.getProvider(),
          rate.getRegion(),
          rate.getResourceType(),
          rate.getUnit(),
          rate.getCurrency(),
          rate.getRate(),
          rate.getEffectiveFrom(),
          rate.getSource());
    }
  }

  /** One environment or preview of the estimate. */
  public record CostItem(
      String kind,
      UUID environmentId,
      UUID previewId,
      String label,
      int replicas,
      BigDecimal vcpu,
      int memoryMb,
      BigDecimal storageGb,
      BigDecimal cpuCost,
      BigDecimal memoryCost,
      BigDecimal storageCost,
      BigDecimal total,
      Map<String, Object> usage,
      List<String> assumptions) {}

  public record TrendPoint(Instant time, double value) {}

  public record EnvironmentTrend(
      UUID environmentId,
      String label,
      BigDecimal allocatedVcpu,
      int allocatedMemoryMb,
      List<TrendPoint> cpuPercentOfCore,
      List<TrendPoint> memoryMb) {}

  public record RecommendationResponse(
      UUID id,
      UUID projectId,
      UUID environmentId,
      UUID previewId,
      RecommendationType type,
      String title,
      String summary,
      Map<String, Object> evidence,
      BigDecimal savingsLow,
      BigDecimal savingsHigh,
      String currency,
      RecommendationStatus status,
      String explanation,
      String explanationMode,
      String reviewedBy,
      Instant reviewedAt,
      String reviewNote,
      Instant createdAt,
      Instant updatedAt) {
    public static RecommendationResponse from(CostRecommendation r, String reviewedBy) {
      return new RecommendationResponse(
          r.getId(),
          r.getProjectId(),
          r.getEnvironmentId(),
          r.getPreviewId(),
          r.getRecommendationType(),
          r.getTitle(),
          r.getSummary(),
          r.getEvidenceJson(),
          r.getEstimatedSavingsLow(),
          r.getEstimatedSavingsHigh(),
          r.getCurrency(),
          r.getStatus(),
          r.getExplanation(),
          r.getExplanationMode(),
          reviewedBy,
          r.getReviewedAt(),
          r.getReviewNote(),
          r.getCreatedAt(),
          r.getUpdatedAt());
    }
  }

  /**
   * @param estimateNotice always shown with the numbers: these are not provider bills
   */
  public record ProjectCostResponse(
      UUID projectId,
      String currency,
      Instant calculatedAt,
      Instant periodStart,
      Instant periodEnd,
      int hoursPerMonth,
      BigDecimal totalMonthly,
      String estimateNotice,
      List<CostItem> items,
      List<RateResponse> rates,
      List<String> assumptions,
      List<RecommendationResponse> recommendations,
      List<EnvironmentTrend> trends) {}

  public record ProjectCostSummary(
      UUID projectId,
      String projectName,
      BigDecimal totalMonthly,
      Instant calculatedAt,
      long openRecommendations,
      BigDecimal potentialSavingsHigh) {}

  public record OrganizationCostSummary(
      UUID organizationId,
      String currency,
      BigDecimal totalMonthly,
      BigDecimal potentialSavingsHigh,
      String estimateNotice,
      List<ProjectCostSummary> projects) {}

  public record ReviewRequest(@NotNull Decision decision, @Size(max = 1000) String note) {
    public enum Decision {
      ACCEPT,
      DISMISS
    }
  }
}
