package com.cloudflow.canary.repository;

import com.cloudflow.canary.domain.CanaryRollout;
import com.cloudflow.canary.domain.RolloutStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CanaryRolloutRepository extends JpaRepository<CanaryRollout, UUID> {

  List<CanaryRollout> findAllByStatusIn(Collection<RolloutStatus> statuses);

  Optional<CanaryRollout> findFirstByEnvironmentIdAndStatusIn(
      UUID environmentId, Collection<RolloutStatus> statuses);

  List<CanaryRollout> findTop20ByEnvironmentIdOrderByCreatedAtDesc(UUID environmentId);

  List<CanaryRollout> findTop50ByProjectIdOrderByCreatedAtDesc(UUID projectId);
}
