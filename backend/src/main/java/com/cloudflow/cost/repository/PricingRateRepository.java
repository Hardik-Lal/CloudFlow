package com.cloudflow.cost.repository;

import com.cloudflow.cost.domain.PricingRate;
import com.cloudflow.cost.domain.ResourceType;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PricingRateRepository extends JpaRepository<PricingRate, UUID> {

  /** Rates in effect on {@code day}, newest first. */
  @Query(
      "select r from PricingRate r where r.provider = :provider and r.region = :region"
          + " and r.resourceType = :type and r.effectiveFrom <= :day"
          + " and (r.effectiveTo is null or r.effectiveTo > :day) order by r.effectiveFrom desc")
  List<PricingRate> findEffective(String provider, String region, ResourceType type, LocalDate day);
}
