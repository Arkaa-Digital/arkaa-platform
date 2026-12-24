package com.arkaa.order.adapter.out.persistence;

import com.arkaa.order.application.EncounterReferenceRepository;
import com.arkaa.order.application.EncounterReferences;
import com.arkaa.order.domain.EncounterReferenceStatus;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes encounter references through the consumer's own connection pool, whose role may write only
 * the reference and inbox tables; the application role keeps read-only access.
 */
public final class EncounterReferenceStore implements EncounterReferenceRepository, AutoCloseable {
  private static final String ORDER =
      Arrays.stream(EncounterReferenceStatus.values())
          .map(status -> "'" + status.name() + "'")
          .collect(Collectors.joining(",", "ARRAY[", "]::text[]"));
  private final DataSource source;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;

  public EncounterReferenceStore(DataSource source) {
    this.source = source;
    jdbc = JdbcClient.create(source);
    transactions = new TransactionTemplate(new JdbcTransactionManager(source));
  }

  @Override
  public boolean record(EncounterEvent event) {
    return Boolean.TRUE.equals(transactions.execute(status -> apply(event)));
  }

  private boolean apply(EncounterEvent event) {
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
                INSERT INTO order_service.processed_event
                  (tenant_id, consumer, event_id, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """)
            .params(
                event.tenantId(),
                EncounterReferences.CONSUMER,
                event.eventId(),
                event.actorId(),
                event.actorId())
            .update();
    if (received == 0) {
      return false;
    }
    jdbc.sql(
            """
            INSERT INTO order_service.encounter_reference AS r
              (id, tenant_id, facility_id, patient_id, status, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE
            SET status = EXCLUDED.status, updated_by = EXCLUDED.updated_by
            WHERE r.tenant_id = EXCLUDED.tenant_id
              AND array_position(%1$s, EXCLUDED.status::text) > array_position(%1$s, r.status::text)
            """
                .formatted(ORDER))
        .params(
            event.encounterId(),
            event.tenantId(),
            event.facilityId(),
            event.patientId(),
            event.status().name(),
            event.actorId(),
            event.actorId())
        .update();
    return true;
  }

  @Override
  public void close() throws Exception {
    if (source instanceof AutoCloseable closeable) {
      closeable.close();
    }
  }
}
