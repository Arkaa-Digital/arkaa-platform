package com.arkaa.platform.events;

import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

final class JdbcOutbox implements EventPublisher {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final String table;

  JdbcOutbox(JdbcTemplate jdbc, ObjectMapper json, String schema) {
    this.jdbc = jdbc;
    this.json = json;
    table = EventTransactions.schema(schema) + ".outbox";
  }

  @Override
  public void publish(EventEnvelope event) {
    var context = EventTransactions.require(event);
    lock(event.tenantId(), false);
    var payload =
        json.writeValueAsString(
            Map.of(
                "specversion",
                "1.0",
                "id",
                event.eventId(),
                "source",
                event.source(),
                "type",
                event.type(),
                "time",
                event.occurredAt().toString(),
                "subject",
                event.subject(),
                "data",
                Map.of(
                    "eventId",
                    event.eventId(),
                    "occurredAt",
                    event.occurredAt().toString(),
                    "tenantId",
                    event.tenantId(),
                    "facilityId",
                    event.facilityId(),
                    "actorId",
                    event.actorId(),
                    "traceId",
                    event.traceId(),
                    "data",
                    event.data())));
    jdbc.update(
        "INSERT INTO "
            + table
            + " (tenant_id, event_id, facility_id, subject, payload, created_by, updated_by)"
            + " VALUES (?, ?, ?, ?, ?::jsonb, ?, ?)",
        event.tenantId(),
        event.eventId(),
        event.facilityId(),
        event.subject(),
        payload,
        context.actorId(),
        context.actorId());
  }

  int relay(int limit, BiConsumer<String, String> send) {
    if (limit < 1) {
      throw new IllegalArgumentException("Batch size must be positive");
    }
    var context = EventTransactions.require();
    var tenant = context.tenant().tenantId();
    if (!lock(tenant, true)) {
      return 0;
    }
    var pending =
        jdbc.query(
            "SELECT event_id, subject, payload FROM "
                + table
                + " WHERE tenant_id = ? AND published_at IS NULL ORDER BY sequence_id LIMIT ?",
            (row, index) ->
                new Pending(row.getObject(1, UUID.class), row.getString(2), row.getString(3)),
            tenant,
            limit);
    for (var event : pending) {
      send.accept(event.subject(), event.payload());
      jdbc.update(
          "UPDATE "
              + table
              + " SET published_at = now(), updated_at = now(), "
              + "updated_by = ?, version = version + 1 WHERE tenant_id = ? AND event_id = ?",
          context.actorId(),
          tenant,
          event.id());
    }
    return pending.size();
  }

  private boolean lock(UUID tenant, boolean tryOnly) {
    // Allocate sequence numbers and relay in commit order for this schema and tenant.
    String function = tryOnly ? "pg_try_advisory_xact_lock" : "pg_advisory_xact_lock";
    return jdbc.queryForObject(
        "SELECT " + function + "(hashtextextended(?, 0))",
        (result, index) -> !tryOnly || result.getBoolean(1),
        table + ":" + tenant);
  }

  private record Pending(UUID id, String subject, String payload) {}
}
