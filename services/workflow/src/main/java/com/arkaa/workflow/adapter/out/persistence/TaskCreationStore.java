package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.domain.TaskAssignment;
import com.arkaa.workflow.domain.TaskOutcome.Kind;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.annotation.Transactional;

public class TaskCreationStore {
  private final NamedParameterJdbcOperations jdbc;

  public TaskCreationStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  /** Returns false if the identifier was already allocated. */
  @Transactional
  public boolean create(
      UUID task, UUID facility, UUID requester, TaskAssignment assignment, Kind kind, Instant due) {
    var parameters =
        new MapSqlParameterSource()
            .addValue("task", task)
            .addValue("tenant", assignment.tenantId())
            .addValue("facility", facility)
            .addValue("kind", kind.name())
            .addValue("assignee_user", assignment.userId())
            .addValue("assignee_role", assignment.roleCode())
            .addValue("requester", requester)
            .addValue("due", OffsetDateTime.ofInstant(due, ZoneOffset.UTC));
    return jdbc.update(
            """
            INSERT INTO workflow_service.human_task
              (id, tenant_id, facility_id, kind, assignee_user, assignee_role, requester_id,
               due_at, created_by, updated_by)
            VALUES (:task, :tenant, :facility, :kind, :assignee_user, :assignee_role, :requester,
                    :due, :requester, :requester)
            ON CONFLICT (id) DO NOTHING
            """,
            parameters)
        == 1;
  }
}
