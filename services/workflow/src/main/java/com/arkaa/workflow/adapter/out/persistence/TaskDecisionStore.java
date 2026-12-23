package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.application.TaskDecisions;
import com.arkaa.workflow.application.TaskInbox;
import com.arkaa.workflow.domain.TaskOutcome;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class TaskDecisionStore implements TaskDecisions.Store {
  private final NamedParameterJdbcOperations jdbc;

  public TaskDecisionStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional
  public boolean decide(TaskInbox.Scope scope, UUID task, TaskOutcome outcome) {
    var roles = scope.roles();
    var parameters =
        new MapSqlParameterSource()
            .addValue("tenant", scope.tenant())
            .addValue("facility", scope.facility())
            .addValue("actor", scope.actor())
            .addValue("roles", roles.isEmpty() ? Set.of("") : roles)
            .addValue("membership_confirmed", !roles.isEmpty())
            .addValue("task", task)
            .addValue("kind", outcome.kind().name())
            .addValue("decision", outcome.decision().name())
            .addValue("comment", outcome.comment());
    return jdbc.update(
            """
            UPDATE workflow_service.human_task
            SET decision = :decision, decided_by = :actor, decided_at = statement_timestamp(),
                decision_comment = :comment, updated_by = :actor, updated_at = statement_timestamp(),
                version = version + 1
            WHERE tenant_id = :tenant AND facility_id = :facility AND id = :task AND kind = :kind
              AND deleted_at IS NULL AND decision IS NULL
              AND (assignee_user = :actor OR assignee_role IN (:roles))
              AND (kind <> 'APPROVAL' OR (:membership_confirmed AND requester_id <> :actor))
            """,
            parameters)
        == 1;
  }
}
