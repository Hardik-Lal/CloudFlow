package com.cloudflow.agent.repository;

import com.cloudflow.agent.domain.AgentAction;
import com.cloudflow.agent.domain.AgentActionStatus;
import com.cloudflow.agent.domain.AgentTool;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AgentActionRepository extends JpaRepository<AgentAction, UUID> {

  List<AgentAction> findAllBySessionIdOrderByCreatedAtAsc(UUID sessionId);

  List<AgentAction> findAllByProjectIdAndStatusOrderByCreatedAtAsc(
      UUID projectId, AgentActionStatus status);

  /** A pending proposal of the same tool for the same environment, so repeats reuse it. */
  Optional<AgentAction> findFirstBySessionIdAndToolNameAndEnvironmentIdAndStatus(
      UUID sessionId, AgentTool toolName, UUID environmentId, AgentActionStatus status);

  /**
   * Moves the action from {@code from} to {@code to} only if it is still in {@code from}. Of two
   * concurrent approvals exactly one sees 1; the other sees 0 and does nothing.
   */
  @Transactional
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      "update AgentAction a set a.status = :to, a.updatedAt = CURRENT_TIMESTAMP"
          + " where a.id = :id and a.status = :from")
  int transition(
      @Param("id") UUID id,
      @Param("from") AgentActionStatus from,
      @Param("to") AgentActionStatus to);
}
