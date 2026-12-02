package com.cloudflow.canary.repository;

import com.cloudflow.canary.domain.CanaryRolloutStage;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CanaryRolloutStageRepository extends JpaRepository<CanaryRolloutStage, UUID> {

  List<CanaryRolloutStage> findAllByRolloutIdOrderByStageNumberAsc(UUID rolloutId);

  List<CanaryRolloutStage> findAllByRolloutIdInOrderByStageNumberAsc(Collection<UUID> rolloutIds);

  Optional<CanaryRolloutStage> findByRolloutIdAndStageNumber(UUID rolloutId, int stageNumber);
}
