package com.arkaa.workflow.adapter.out.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.annotation.Transactional;

public class ProcessWaitStore {
  private static final String PENDING =
      """
      WHERE tenant_id = :tenant AND facility_id = :facility AND run_id = :run AND id = :step
        AND resumed_at IS NULL AND deleted_at IS NULL
      """;

  private final NamedParameterJdbcOperations jdbc;

  public ProcessWaitStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional
  public boolean registerTimer(Scope scope, UUID run, UUID step, Instant dueAt) {
    return register(
        parameters(scope, run, step)
            .addValue("due", timestamp(dueAt))
            .addValue("event", null)
            .addValue("correlation", null));
  }

  @Transactional
  public boolean registerEvent(Scope scope, UUID run, UUID step, String event, UUID correlation) {
    return register(
        parameters(scope, run, step)
            .addValue("due", null)
            .addValue("event", Objects.requireNonNull(event))
            .addValue("correlation", Objects.requireNonNull(correlation)));
  }

  private boolean register(MapSqlParameterSource parameters) {
    return jdbc.update(
            """
            INSERT INTO workflow_service.process_wait
              (id, tenant_id, facility_id, run_id, due_at, event_type, correlation_id,
               created_by, updated_by)
            VALUES (:step, :tenant, :facility, :run, :due, :event, :correlation, :actor, :actor)
            ON CONFLICT (id) DO NOTHING
            """,
            parameters)
        == 1;
  }

  @Transactional
  public boolean resumeTimer(Scope scope, UUID run, UUID step, Instant now) {
    var parameters = parameters(scope, run, step).addValue("now", timestamp(now));
    return jdbc.update(
            """
            UPDATE workflow_service.process_wait
            SET resumed_at = :now, updated_by = :actor, updated_at = statement_timestamp(),
                version = version + 1
            """
                + PENDING
                + " AND due_at <= :now",
            parameters)
        == 1;
  }

  @Transactional
  public boolean resumeEvent(
      Scope scope, UUID run, UUID step, String event, UUID correlation, UUID delivered) {
    var parameters =
        parameters(scope, run, step)
            .addValue("event", Objects.requireNonNull(event))
            .addValue("correlation", Objects.requireNonNull(correlation))
            .addValue("delivered", Objects.requireNonNull(delivered));
    return jdbc.update(
            """
            UPDATE workflow_service.process_wait
            SET resumed_at = statement_timestamp(), resumed_event_id = :delivered,
                updated_by = :actor, updated_at = statement_timestamp(), version = version + 1
            """
                + PENDING
                + " AND event_type = :event AND correlation_id = :correlation",
            parameters)
        == 1;
  }

  @Transactional(readOnly = true)
  public boolean hasResumed(Scope scope, UUID run, UUID step) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1 FROM workflow_service.process_wait
              WHERE tenant_id = :tenant AND facility_id = :facility AND run_id = :run AND id = :step
                AND resumed_at IS NOT NULL AND deleted_at IS NULL
            )
            """,
            parameters(scope, run, step),
            Boolean.class));
  }

  @Transactional(readOnly = true)
  public List<Wait> dueTimers(Scope scope, Instant now, int limit) {
    return find(
        " AND due_at <= :now ORDER BY due_at, id LIMIT :limit",
        lookupParameters(scope, limit).addValue("now", timestamp(now)));
  }

  @Transactional(readOnly = true)
  public List<Wait> matchingEvents(Scope scope, String event, UUID correlation, int limit) {
    return find(
        " AND event_type = :event AND correlation_id = :correlation ORDER BY id LIMIT :limit",
        lookupParameters(scope, limit)
            .addValue("event", Objects.requireNonNull(event))
            .addValue("correlation", Objects.requireNonNull(correlation)));
  }

  private List<Wait> find(String filter, MapSqlParameterSource parameters) {
    return jdbc.query(
        """
        SELECT run_id, id FROM workflow_service.process_wait
        WHERE tenant_id = :tenant AND facility_id = :facility
          AND resumed_at IS NULL AND deleted_at IS NULL
        """
            + filter,
        parameters,
        (row, index) ->
            new Wait(row.getObject("run_id", UUID.class), row.getObject("id", UUID.class)));
  }

  private static MapSqlParameterSource lookupParameters(Scope scope, int limit) {
    if (limit < 1 || limit > 100) {
      throw new IllegalArgumentException("Limit must be between 1 and 100");
    }
    return new MapSqlParameterSource()
        .addValue("tenant", scope.tenant())
        .addValue("facility", scope.facility())
        .addValue("limit", limit);
  }

  public record Wait(UUID run, UUID step) {}

  private static MapSqlParameterSource parameters(Scope scope, UUID run, UUID step) {
    return new MapSqlParameterSource()
        .addValue("tenant", scope.tenant())
        .addValue("facility", scope.facility())
        .addValue("actor", scope.actor())
        .addValue("run", Objects.requireNonNull(run))
        .addValue("step", Objects.requireNonNull(step));
  }

  private static OffsetDateTime timestamp(Instant value) {
    return OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
  }

  public record Scope(UUID tenant, UUID facility, UUID actor) {
    public Scope {
      Objects.requireNonNull(tenant);
      Objects.requireNonNull(facility);
      Objects.requireNonNull(actor);
    }
  }
}
