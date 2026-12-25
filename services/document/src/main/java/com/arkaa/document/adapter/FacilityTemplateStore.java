package com.arkaa.document.adapter;

import com.arkaa.document.application.FacilityTemplateEvents;
import com.arkaa.document.application.FacilityTemplateEvents.Seed;
import com.arkaa.kernel.domain.UuidV7;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes facility default templates through the consumer's own connection pool, whose role may only
 * read and insert templates and the inbox; it never updates or deletes a template.
 */
public final class FacilityTemplateStore
    implements FacilityTemplateEvents.Repository, AutoCloseable {
  private final HikariDataSource pool;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final UuidV7 ids = new UuidV7();

  /** Opens the consumer's own small pool with the consumer role's credentials. */
  public FacilityTemplateStore(String url, String username, String password) {
    var config = new HikariConfig();
    config.setPoolName("document-facility-template");
    config.setJdbcUrl(url);
    config.setUsername(username);
    config.setPassword(password);
    config.setMaximumPoolSize(2);
    pool = new HikariDataSource(config);
    jdbc = JdbcClient.create(pool);
    transactions = new TransactionTemplate(new JdbcTransactionManager(pool));
  }

  /** Uses a data source owned by the caller; for tests. */
  FacilityTemplateStore(DataSource source) {
    pool = null;
    jdbc = JdbcClient.create(source);
    transactions = new TransactionTemplate(new JdbcTransactionManager(source));
  }

  @Override
  public boolean seed(Seed seed) {
    return Boolean.TRUE.equals(transactions.execute(status -> apply(seed)));
  }

  private boolean apply(Seed seed) {
    var actor = FacilityTemplateEvents.SYSTEM_ACTOR;
    jdbc.sql(
            """
            SELECT pg_catalog.set_config('app.tenant_id', ?, true),
                   pg_catalog.set_config('app.actor_id', ?, true)
            """)
        .params(seed.tenantId().toString(), actor.toString())
        .query()
        .singleRow();
    int received =
        jdbc.sql(
                """
                INSERT INTO document_service.processed_event
                  (tenant_id, consumer, event_id, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """)
            .params(seed.tenantId(), FacilityTemplateEvents.CONSUMER, seed.eventId(), actor, actor)
            .update();
    if (received == 0) {
      return false;
    }
    for (var t : seed.templates()) {
      jdbc.sql(
              """
              INSERT INTO document_service.document_template_master
                (id, tenant_id, template_code, module_code, facility_id, language, paper_size,
                 html_body, css, version_no, is_default, status, created_by, updated_by)
              SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true, 'PUBLISHED', ?, ?
              WHERE NOT EXISTS (
                SELECT 1 FROM document_service.document_template_master
                WHERE tenant_id = ? AND facility_id = ? AND template_code = ? AND language = ?)
              ON CONFLICT DO NOTHING
              """)
          .params(ids.generate(), seed.tenantId(), t.code(), t.module(), seed.facilityId())
          .params(t.language(), t.paper(), t.html(), t.css(), t.version(), actor, actor)
          .params(seed.tenantId(), seed.facilityId(), t.code(), t.language())
          .update();
    }
    return true;
  }

  @Override
  public void close() {
    if (pool != null) {
      pool.close();
    }
  }
}
