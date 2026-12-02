package com.cloudflow.cost.repository;

import com.cloudflow.cost.domain.CostRecommendation;
import com.cloudflow.cost.domain.RecommendationType;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CostRecommendationRepository extends JpaRepository<CostRecommendation, UUID> {

  List<CostRecommendation> findAllByProjectIdOrderByCreatedAtDesc(UUID projectId);

  List<CostRecommendation> findAllByProjectIdAndRecommendationType(
      UUID projectId, RecommendationType type);
}
