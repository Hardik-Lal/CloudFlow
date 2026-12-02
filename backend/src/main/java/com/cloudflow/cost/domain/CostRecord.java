package com.cloudflow.cost.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One resource line of an estimate: quantity × rate × hours, with the assumptions used, so every
 * number can be reproduced from the stored row.
 */
@Entity
@Table(name = "resource_cost_records")
public class CostRecord {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, updatable = false)
  private UUID projectId;

  private UUID environmentId;
  private UUID previewId;

  @Column(nullable = false, updatable = false)
  private UUID calculationId;

  @Column(nullable = false)
  private Instant periodStart;

  @Column(nullable = false)
  private Instant periodEnd;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private ResourceType resourceType;

  @Column(nullable = false)
  private BigDecimal quantity;

  @Column(nullable = false)
  private String unit;

  @Column(nullable = false)
  private BigDecimal billableHours;

  @Column(nullable = false)
  private BigDecimal estimatedCost;

  @Column(nullable = false)
  private String currency;

  @Column(nullable = false)
  private UUID pricingRateId;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false)
  private Map<String, Object> assumptionsJson;

  @CreationTimestamp
  @Column(nullable = false, updatable = false)
  private Instant createdAt;

  protected CostRecord() {}

  public CostRecord(
      UUID organizationId,
      UUID projectId,
      UUID environmentId,
      UUID previewId,
      UUID calculationId,
      Instant periodStart,
      Instant periodEnd,
      CostCalculation.Line line,
      UUID pricingRateId,
      Map<String, Object> assumptions) {
    this.organizationId = organizationId;
    this.projectId = projectId;
    this.environmentId = environmentId;
    this.previewId = previewId;
    this.calculationId = calculationId;
    this.periodStart = periodStart;
    this.periodEnd = periodEnd;
    this.resourceType = line.resourceType();
    this.quantity = line.quantity();
    this.unit = line.unit();
    this.billableHours = line.billableHours();
    this.estimatedCost = line.monthlyCost();
    this.currency = line.currency();
    this.pricingRateId = pricingRateId;
    this.assumptionsJson = assumptions;
  }

  public UUID getId() {
    return id;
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

  public UUID getCalculationId() {
    return calculationId;
  }

  public Instant getPeriodStart() {
    return periodStart;
  }

  public Instant getPeriodEnd() {
    return periodEnd;
  }

  public ResourceType getResourceType() {
    return resourceType;
  }

  public BigDecimal getQuantity() {
    return quantity;
  }

  public String getUnit() {
    return unit;
  }

  public BigDecimal getBillableHours() {
    return billableHours;
  }

  public BigDecimal getEstimatedCost() {
    return estimatedCost;
  }

  public String getCurrency() {
    return currency;
  }

  public UUID getPricingRateId() {
    return pricingRateId;
  }

  public Map<String, Object> getAssumptionsJson() {
    return assumptionsJson;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
