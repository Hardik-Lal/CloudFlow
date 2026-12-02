package com.cloudflow.cost.repository;

import com.cloudflow.cost.domain.CostRecord;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CostRecordRepository extends JpaRepository<CostRecord, UUID> {

  Optional<CostRecord> findFirstByProjectIdOrderByCreatedAtDesc(UUID projectId);

  List<CostRecord> findAllByCalculationId(UUID calculationId);
}
