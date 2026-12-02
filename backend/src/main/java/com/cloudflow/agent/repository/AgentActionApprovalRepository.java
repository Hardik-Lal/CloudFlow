package com.cloudflow.agent.repository;

import com.cloudflow.agent.domain.AgentActionApproval;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentActionApprovalRepository extends JpaRepository<AgentActionApproval, UUID> {

  Optional<AgentActionApproval> findByActionId(UUID actionId);

  List<AgentActionApproval> findAllByActionIdIn(Collection<UUID> actionIds);
}
