package com.arkaa.platform.events;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class EventMaintenance {
  public interface TenantSource {
    Iterable<TenantContext> tenants();

    UUID systemActor();
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final ObjectProvider<TenantSource> tenants;
  private final ObjectProvider<KafkaEventRelay> relay;
  private final String schema;
  private final Duration retention;

  EventMaintenance(
      JdbcTemplate jdbc,
      PlatformTransactionManager manager,
      ObjectProvider<TenantSource> tenants,
      ObjectProvider<KafkaEventRelay> relay,
      String schema,
      Duration retention) {
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(manager);
    this.tenants = tenants;
    this.relay = relay;
    this.schema = EventTransactions.schema(schema);
    this.retention = retention;
    if (retention.isNegative()) {
      throw new IllegalArgumentException("Event retention must be nonnegative");
    }
  }

  @Scheduled(fixedDelayString = "${arkaa.events.batch-delay:PT30S}")
  public void run() {
    var source = tenants.getIfAvailable();
    if (source == null) {
      return;
    }
    var worker = relay.getIfAvailable();
    for (var tenant : source.tenants()) {
      try {
        PersistenceContext.run(
            tenant,
            source.systemActor(),
            () -> {
              if (worker != null) {
                worker.relayBatch(100);
              }
              if (!retention.isZero()) {
                transactions.executeWithoutResult(status -> prune(worker != null));
              }
            });
      } catch (RuntimeException failure) {
        LoggerFactory.getLogger(EventMaintenance.class)
            .warn("Event maintenance failed for tenant {}", tenant.tenantId(), failure);
      }
    }
  }

  private void prune(boolean distributed) {
    String table = distributed ? "outbox_event" : "event_publication";
    String completed = distributed ? "published_at" : "completion_date";
    jdbc.update(
        "DELETE FROM " + schema + "." + table + " WHERE tenant_id = ? AND " + completed + " < ?",
        PersistenceContext.require().tenant().tenantId(),
        Timestamp.from(Instant.now().minus(retention)));
  }
}
