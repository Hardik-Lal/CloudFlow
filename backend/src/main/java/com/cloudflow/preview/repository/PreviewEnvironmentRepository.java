package com.cloudflow.preview.repository;

import com.cloudflow.preview.domain.PreviewEnvironment;
import com.cloudflow.preview.domain.PreviewStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PreviewEnvironmentRepository extends JpaRepository<PreviewEnvironment, UUID> {

  List<PreviewEnvironment> findAllByProjectIdOrderByPullRequestNumberDesc(UUID projectId);

  Optional<PreviewEnvironment> findByProjectIdAndPullRequestNumber(UUID projectId, int number);

  long countByProjectIdAndStatusNot(UUID projectId, PreviewStatus status);

  List<PreviewEnvironment> findAllByStatusNotAndExpiresAtBefore(PreviewStatus status, Instant now);

  List<PreviewEnvironment> findAllByStatusIn(Collection<PreviewStatus> statuses);

  List<PreviewEnvironment> findAllByStatus(PreviewStatus status);

  List<PreviewEnvironment> findAllByStatusNot(PreviewStatus status);
}
