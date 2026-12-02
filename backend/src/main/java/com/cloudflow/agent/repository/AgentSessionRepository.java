package com.cloudflow.agent.repository;

import com.cloudflow.agent.domain.AgentSession;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentSessionRepository extends JpaRepository<AgentSession, UUID> {

  List<AgentSession> findTop20ByProjectIdAndUserIdOrderByUpdatedAtDesc(UUID projectId, UUID userId);
}
