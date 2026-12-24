package com.arkaa.encounter.adapter.out.persistence;

import com.arkaa.encounter.application.PatientReferenceRepository;
import com.arkaa.encounter.application.PatientReferences;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes patient references through the consumer's own connection pool, whose role may write only
 * the reference and inbox tables; the application role keeps read-only access.
 */
public final class PatientReferenceStore implements PatientReferenceRepository, AutoCloseable {
  private final HikariDataSource source;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;

  /** Opens the consumer's own small pool with the consumer role's credentials. */
  public PatientReferenceStore(String url, String username, String password) {
    var config = new HikariConfig();
    config.setPoolName("patient-reference");
    config.setJdbcUrl(url);
    config.setUsername(username);
    config.setPassword(password);
    config.setMaximumPoolSize(2);
    source = new HikariDataSource(config);
    jdbc = JdbcClient.create(source);
    transactions = new TransactionTemplate(new JdbcTransactionManager(source));
  }

  @Override
  public boolean record(PatientEvent event) {
    return Boolean.TRUE.equals(transactions.execute(status -> apply(event)));
  }

  private boolean apply(PatientEvent event) {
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
                INSERT INTO encounter_service.processed_event
                  (tenant_id, consumer, event_id, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """)
            .params(
                event.tenantId(),
                PatientReferences.CONSUMER,
                event.eventId(),
                event.actorId(),
                event.actorId())
            .update();
    if (received == 0) {
      return false;
    }
    jdbc.sql(
            """
            INSERT INTO encounter_service.patient_reference AS r
              (id, tenant_id, facility_id, status, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE
            SET status = EXCLUDED.status, updated_by = EXCLUDED.updated_by
            WHERE r.tenant_id = EXCLUDED.tenant_id
              AND array_position(ARRAY['ACTIVE','INACTIVE','DECEASED','MERGED'], EXCLUDED.status::text)
                > array_position(ARRAY['ACTIVE','INACTIVE','DECEASED','MERGED'], r.status::text)
            """)
        .params(
            event.patientId(),
            event.tenantId(),
            event.facilityId(),
            event.status().name(),
            event.actorId(),
            event.actorId())
        .update();
    return true;
  }

  @Override
  public void close() {
    source.close();
  }
}
