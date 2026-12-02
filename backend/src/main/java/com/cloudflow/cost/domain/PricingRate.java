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
import java.time.LocalDate;
import java.util.UUID;

/** A versioned price from the catalog (e.g. USD per vCPU-hour from a date). */
@Entity
@Table(name = "cloud_pricing_rates")
public class PricingRate {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(nullable = false)
  private String provider;

  @Column(nullable = false)
  private String region;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private ResourceType resourceType;

  @Column(nullable = false)
  private String unit;

  @Column(nullable = false)
  private String currency;

  @Column(nullable = false)
  private BigDecimal rate;

  @Column(nullable = false)
  private LocalDate effectiveFrom;

  private LocalDate effectiveTo;

  @Column(nullable = false)
  private String source;

  protected PricingRate() {}

  public PricingRate(
      ResourceType resourceType, String unit, String currency, BigDecimal rate, String source) {
    this.provider = "TEST";
    this.region = "test";
    this.resourceType = resourceType;
    this.unit = unit;
    this.currency = currency;
    this.rate = rate;
    this.effectiveFrom = LocalDate.of(2026, 1, 1);
    this.source = source;
  }

  public UUID getId() {
    return id;
  }

  public String getProvider() {
    return provider;
  }

  public String getRegion() {
    return region;
  }

  public ResourceType getResourceType() {
    return resourceType;
  }

  public String getUnit() {
    return unit;
  }

  public String getCurrency() {
    return currency;
  }

  public BigDecimal getRate() {
    return rate;
  }

  public LocalDate getEffectiveFrom() {
    return effectiveFrom;
  }

  public LocalDate getEffectiveTo() {
    return effectiveTo;
  }

  public String getSource() {
    return source;
  }
}
