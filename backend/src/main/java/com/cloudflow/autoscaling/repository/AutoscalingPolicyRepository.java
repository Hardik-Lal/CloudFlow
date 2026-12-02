package com.cloudflow.autoscaling.repository;

import com.cloudflow.autoscaling.domain.AutoscalingPolicy;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AutoscalingPolicyRepository extends JpaRepository<AutoscalingPolicy, UUID> {

  Optional<AutoscalingPolicy> findByEnvironmentId(UUID environmentId);

  List<AutoscalingPolicy> findAllByProjectId(UUID projectId);

  List<AutoscalingPolicy> findAllByEnabledTrue();
}
