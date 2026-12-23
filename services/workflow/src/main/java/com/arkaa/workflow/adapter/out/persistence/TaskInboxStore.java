package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.application.TaskInbox;
import com.arkaa.workflow.domain.TaskOutcome.Kind;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class TaskInboxStore implements TaskInbox.Store {
  private static final String OPEN =
      """
      SELECT id, kind, due_at FROM workflow_service.human_task
      WHERE tenant_id = :tenant AND facility_id = :facility
        AND decision IS NULL AND deleted_at IS NULL
        AND ((:include_user AND assignee_user = :actor) OR (:include_role AND assignee_role IN (:roles)))
      """;
  private static final String AFTER = " AND (due_at, id) > (:due, :id)";
  private static final String PAGE = " ORDER BY due_at, id LIMIT :limit";

  private final NamedParameterJdbcOperations jdbc;

  public TaskInboxStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public List<TaskInbox.Item> open(
      TaskInbox.Scope scope, TaskInbox.Assignment assignment, TaskInbox.After after, int limit) {
    var roles = scope.roles();
    var parameters =
        new MapSqlParameterSource()
            .addValue("tenant", scope.tenant())
            .addValue("facility", scope.facility())
            .addValue("actor", scope.actor())
            .addValue("include_user", assignment != TaskInbox.Assignment.ROLE)
            .addValue("include_role", assignment != TaskInbox.Assignment.USER && !roles.isEmpty())
            .addValue("roles", roles.isEmpty() ? Set.of("") : roles)
            .addValue("limit", limit);
    String sql = OPEN;
    if (after != null) {
      sql += AFTER;
      parameters.addValue("due", OffsetDateTime.ofInstant(after.dueAt(), ZoneOffset.UTC));
      parameters.addValue("id", after.id());
    }
    return jdbc.query(
        sql + PAGE,
        parameters,
        (row, index) ->
            new TaskInbox.Item(
                row.getObject("id", UUID.class),
                Kind.valueOf(row.getString("kind")),
                row.getObject("due_at", OffsetDateTime.class).toInstant()));
  }
}
