package com.cloudflow.cost.domain;

import com.cloudflow.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Advice with the evidence behind it. It never changes infrastructure by itself. */
@Entity
@Table(name = "cost_optimization_recommendations")
public class CostRecommendation extends BaseEntity {

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  @Column(updatable = false)
  private UUID environmentId;

  @Column(updatable = false)
  private UUID previewId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false)
  private RecommendationType recommendationType;

  @Column(nullable = false)
  private String title;

  @Column(nullable = false)
  private String summary;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false)
  private Map<String, Object> evidenceJson;

  @Column(nullable = false)
  private BigDecimal estimatedSavingsLow;

  @Column(nullable = false)
  private BigDecimal estimatedSavingsHigh;

  @Column(nullable = false)
  private String currency;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private RecommendationStatus status = RecommendationStatus.OPEN;

  private String explanation;
  private String explanationMode;
  private UUID reviewedBy;
  private Instant reviewedAt;
  private String reviewNote;

  protected CostRecommendation() {}

  public CostRecommendation(
      UUID organizationId,
      UUID projectId,
      UUID environmentId,
      UUID previewId,
      RecommendationType recommendationType) {
    this.organizationId = organizationId;
    this.projectId = projectId;
    this.environmentId = environmentId;
    this.previewId = previewId;
    this.recommendationType = recommendationType;
  }

  public void refresh(
      String title,
      String summary,
      Map<String, Object> evidence,
      BigDecimal savingsLow,
      BigDecimal savingsHigh,
      String currency) {
    boolean changed = !summary.equals(this.summary);
    this.title = title;
    this.summary = summary;
    this.evidenceJson = evidence;
    this.estimatedSavingsLow = savingsLow.min(savingsHigh);
    this.estimatedSavingsHigh = savingsHigh.max(savingsLow);
    this.currency = currency;
    if (changed) {
      this.explanation = null; // explain again from the new evidence
      this.explanationMode = null;
    }
  }

  public void review(RecommendationStatus decision, UUID by, String note, Instant at) {
    this.status = decision;
    this.reviewedBy = by;
    this.reviewNote = note;
    this.reviewedAt = at;
  }

  public void conditionCleared() {
    this.status =
        status == RecommendationStatus.ACCEPTED
            ? RecommendationStatus.APPLIED
            : RecommendationStatus.RESOLVED;
  }

  public void explain(String explanation, String mode) {
    this.explanation = explanation;
    this.explanationMode = mode;
  }

  public UUID getOrganizationId() {
    return organizationId;
  }

  public UUID getProjectId() {
    return projectId;
  }

  public UUID getEnvironmentId() {
    return environmentId;
  }

  public UUID getPreviewId() {
    return previewId;
  }

  public RecommendationType getRecommendationType() {
    return recommendationType;
  }

  public String getTitle() {
    return title;
  }

  public String getSummary() {
    return summary;
  }

  public Map<String, Object> getEvidenceJson() {
    return evidenceJson;
  }

  public BigDecimal getEstimatedSavingsLow() {
    return estimatedSavingsLow;
  }

  public BigDecimal getEstimatedSavingsHigh() {
    return estimatedSavingsHigh;
  }

  public String getCurrency() {
    return currency;
  }

  public RecommendationStatus getStatus() {
    return status;
  }

  public String getExplanation() {
    return explanation;
  }

  public String getExplanationMode() {
    return explanationMode;
  }

  public UUID getReviewedBy() {
    return reviewedBy;
  }

  public Instant getReviewedAt() {
    return reviewedAt;
  }

  public String getReviewNote() {
    return reviewNote;
  }
}
