package com.cloudflow.autoscaling.repository;

import com.cloudflow.autoscaling.domain.ScalingEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScalingEventRepository extends JpaRepository<ScalingEvent, Long> {

  List<ScalingEvent> findTop100ByEnvironmentIdOrderByObservedAtDesc(UUID environmentId);
}
