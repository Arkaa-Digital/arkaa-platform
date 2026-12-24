package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.patient.application.FacilityLabelEvents;
import com.arkaa.patient.application.FacilityLabelEvents.LabelEvent;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Timestamp;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes facility labels through the consumer's own connection pool, whose role may write only the
 * label and inbox tables; the application role keeps read-only access.
 */
public final class FacilityLabelStore implements FacilityLabelEvents.Repository, AutoCloseable {
  private final HikariDataSource pool;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;

  /** Opens the consumer's own small pool with the consumer role's credentials. */
  public FacilityLabelStore(String url, String username, String password) {
    var config = new HikariConfig();
    config.setPoolName("patient-facility-label");
    config.setJdbcUrl(url);
    config.setUsername(username);
    config.setPassword(password);
    config.setMaximumPoolSize(2);
    pool = new HikariDataSource(config);
    jdbc = JdbcClient.create(pool);
    transactions = new TransactionTemplate(new JdbcTransactionManager(pool));
  }

  /** Uses a data source owned by the caller; for tests. */
  FacilityLabelStore(DataSource source) {
    pool = null;
    jdbc = JdbcClient.create(source);
    transactions = new TransactionTemplate(new JdbcTransactionManager(source));
  }

  @Override
  public boolean record(LabelEvent event) {
    return Boolean.TRUE.equals(transactions.execute(status -> apply(event)));
  }

  private boolean apply(LabelEvent event) {
    jdbc.sql(
            """
            SELECT pg_catalog.set_config('app.tenant_id', ?, true),
                   pg_catalog.set_config('app.actor_id', ?, true)
            """)
        .params(event.tenantId().toString(), event.actorId().toString())
        .query()
        .singleRow();
    int received =
        jdbc.sql(
                """
                INSERT INTO patient_service.processed_event
                  (tenant_id, consumer, event_id, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """)
            .params(
                event.tenantId(),
                FacilityLabelEvents.CONSUMER,
                event.eventId(),
                event.actorId(),
                event.actorId())
            .update();
    if (received == 0) {
      return false;
    }
    if (!event.labelled()) {
      return true;
    }
    jdbc.sql(
            """
            INSERT INTO patient_service.facility_label AS l
              (id, tenant_id, facility_id, code, name, active, source_event_at, created_by,
               updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE
            SET code = EXCLUDED.code, name = EXCLUDED.name, active = EXCLUDED.active,
                source_event_at = EXCLUDED.source_event_at, updated_by = EXCLUDED.updated_by
            WHERE l.tenant_id = EXCLUDED.tenant_id
              AND l.active
              AND l.source_event_at <= EXCLUDED.source_event_at
            """)
        .params(
            event.facilityId(),
            event.tenantId(),
            event.facilityId(),
            event.code(),
            event.name(),
            event.active(),
            Timestamp.from(event.occurredAt()),
            event.actorId(),
            event.actorId())
        .update();
    return true;
  }

  @Override
  public void close() {
    if (pool != null) {
      pool.close();
    }
  }
}
