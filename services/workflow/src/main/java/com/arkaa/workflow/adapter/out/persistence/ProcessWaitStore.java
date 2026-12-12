package com.arkaa.workflow.adapter.out.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
