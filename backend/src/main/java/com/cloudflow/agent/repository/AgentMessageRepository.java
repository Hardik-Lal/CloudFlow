package com.cloudflow.agent.repository;

import com.cloudflow.agent.domain.AgentMessage;
import com.cloudflow.agent.domain.MessageRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentMessageRepository extends JpaRepository<AgentMessage, UUID> {

  List<AgentMessage> findAllBySessionIdOrderByCreatedAtAsc(UUID sessionId);

  Optional<AgentMessage> findBySessionIdAndClientMessageId(UUID sessionId, UUID clientMessageId);

  Optional<AgentMessage> findFirstBySessionIdAndRoleAndCreatedAtGreaterThanEqualOrderByCreatedAtAsc(
      UUID sessionId, MessageRole role, Instant createdAt);
}
