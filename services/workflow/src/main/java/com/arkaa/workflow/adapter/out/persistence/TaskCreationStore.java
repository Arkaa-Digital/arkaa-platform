package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.application.DiscountProcess;
import com.arkaa.workflow.application.ProcessDispatch;
import com.arkaa.workflow.domain.DiscountApprovalTemplate.Route;
import com.arkaa.workflow.domain.TaskAssignment;
import com.arkaa.workflow.domain.TaskOutcome.Decision;
import com.arkaa.workflow.domain.TaskOutcome.Kind;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.annotation.Transactional;

public class TaskCreationStore implements DiscountProcess.Approvals {
  private final NamedParameterJdbcOperations jdbc;

  public TaskCreationStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  /** Returns false if the identifier was already allocated. */
  @Transactional
  public boolean create(
      UUID task, UUID facility, UUID requester, TaskAssignment assignment, Kind kind, Instant due) {
    return create(task, facility, requester, assignment, kind, due, null);
  }

  @Override
  @Transactional
  public Optional<Decision> openOrRead(
      ProcessDispatch.Request request, UUID task, UUID requester, Route route) {
    var scope = request.scope();
    var assignment = new TaskAssignment(scope.tenant(), null, route.role().name());
    if (create(
        task, scope.facility(), requester, assignment, Kind.APPROVAL, route.dueAt(), scope.run())) {
      return Optional.empty();
    }
    var parameters =
        new MapSqlParameterSource()
            .addValue("tenant", scope.tenant())
            .addValue("facility", scope.facility())
            .addValue("task", task)
            .addValue("run", scope.run())
            .addValue("requester", requester)
            .addValue("role", assignment.roleCode());
    return jdbc
        .query(
            """
            SELECT decision FROM workflow_service.human_task
            WHERE tenant_id = :tenant AND facility_id = :facility AND id = :task AND run_id = :run
              AND requester_id = :requester AND assignee_role = :role AND kind = 'APPROVAL'
              AND deleted_at IS NULL AND decision IS NOT NULL
            """,
            parameters,
            (row, index) -> Decision.valueOf(row.getString(1)))
        .stream()
        .findFirst();
  }

  private boolean create(
      UUID task,
      UUID facility,
      UUID requester,
      TaskAssignment assignment,
      Kind kind,
      Instant due,
      UUID run) {
    var parameters =
        new MapSqlParameterSource()
            .addValue("task", task)
            .addValue("run", run)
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
               due_at, created_by, updated_by, run_id)
            VALUES (:task, :tenant, :facility, :kind, :assignee_user, :assignee_role, :requester,
                    :due, :requester, :requester, :run)
            ON CONFLICT (id) DO NOTHING
            """,
            parameters)
        == 1;
  }
}
