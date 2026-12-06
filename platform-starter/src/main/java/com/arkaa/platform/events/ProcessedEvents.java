package com.arkaa.platform.events;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class ProcessedEvents {
  private final JdbcTemplate jdbc;
  private final String table;

  ProcessedEvents(JdbcTemplate jdbc, String schema) {
    this.jdbc = jdbc;
    table = EventTransactions.schema(schema) + ".processed_event";
  }

  /** Runs a database effect once per consumer and event, in the caller's transaction. */
  public void consumeOnce(String consumer, UUID eventId, Runnable effect) {
    var context = EventTransactions.require();
    int inserted =
        jdbc.update(
            "INSERT INTO "
                + table
                + " (tenant_id, consumer, event_id, created_by, updated_by)"
                + " VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
            context.tenant().tenantId(),
            consumer,
            eventId,
            context.actorId(),
            context.actorId());
    if (inserted == 1) {
      effect.run();
    }
  }
}
