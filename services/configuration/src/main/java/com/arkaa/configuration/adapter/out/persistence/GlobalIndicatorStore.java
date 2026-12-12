package com.arkaa.configuration.adapter.out.persistence;

import com.arkaa.configuration.application.GlobalIndicatorCatalog;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class GlobalIndicatorStore implements GlobalIndicatorCatalog {
  private static final Duration CACHE_TTL = Duration.ofMinutes(5);
  private static final int CACHE_CAPACITY = 512;
  private final JdbcOperations jdbc;
  private final Clock clock;
  private final boolean includeDemo;
  private final LinkedHashMap<Key, Snapshot> cache = new LinkedHashMap<>(16, 0.75f, true);

  public GlobalIndicatorStore(JdbcOperations jdbc, Clock clock, boolean includeDemo) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.includeDemo = includeDemo;
  }

  @Override
  public List<Option> lookup(String indicatorCode) {
    var tenant = PersistenceContext.require().tenant().tenantId();
    if (!TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      return load(indicatorCode, tenant);
    }
    var key = new Key(tenant, indicatorCode, LocalDate.now(clock));
    Instant started = clock.instant();
    synchronized (cache) {
      Snapshot snapshot = cache.get(key);
      if (snapshot != null && started.isBefore(snapshot.expires())) {
        return snapshot.options();
      }
      var values = load(indicatorCode, tenant);
      cache.put(key, new Snapshot(started.plus(CACHE_TTL), values));
      if (cache.size() > CACHE_CAPACITY) {
        cache.pollFirstEntry();
      }
      return values;
    }
  }

  private List<Option> load(String indicatorCode, UUID tenant) {
    var options =
        jdbc.query(
            """
            SELECT d.detail_code, d.detail_value, coalesce(l.display_label, d.display_label), d.demo_only
            FROM configuration_service.global_indicator g
            JOIN configuration_service.global_indicator_detail d ON d.indicator_id = g.id
            LEFT JOIN configuration_service.global_indicator_label l ON l.detail_id = d.id AND l.tenant_id = ?
            WHERE g.indicator_code = ? AND g.is_active AND g.deleted_at IS NULL
              AND d.is_active AND NOT d.is_deprecated AND d.deleted_at IS NULL
              AND (d.effective_from IS NULL OR d.effective_from <= ?)
              AND (d.effective_to IS NULL OR d.effective_to > ?)
              AND (? OR NOT d.demo_only)
            ORDER BY d.sort_order, d.detail_code
            """,
            (row, index) ->
                new Option(row.getString(1), row.getString(2), row.getString(3), row.getBoolean(4)),
            tenant,
            indicatorCode,
            LocalDate.now(clock),
            LocalDate.now(clock),
            includeDemo);
    return List.copyOf(options);
  }

  @Override
  public List<Indicator> indicators(String module) {
    return jdbc.query(
        """
        SELECT indicator_code, indicator_name, is_system_defined
        FROM configuration_service.global_indicator
        WHERE owner_module = ? AND is_active AND deleted_at IS NULL ORDER BY indicator_code
        """,
        (row, index) -> new Indicator(row.getString(1), row.getString(2), row.getBoolean(3)),
        module);
  }

  @Override
  public boolean indicatorExists(String code) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            SELECT EXISTS (SELECT 1 FROM configuration_service.global_indicator
                           WHERE indicator_code = ? AND is_active AND deleted_at IS NULL)
            """,
            Boolean.class,
            code));
  }

  /** Update display text only, using the tenant and actor bound by the caller. */
  @Override
  public boolean overrideLabel(String indicatorCode, String detailCode, String label) {
    if (label.isBlank() || label.length() > 200) {
      throw new IllegalArgumentException("Display text is required and must fit in 200 characters");
    }
    var context = PersistenceContext.require();
    int changed =
        jdbc.update(
            """
            INSERT INTO configuration_service.global_indicator_label
              (id, tenant_id, detail_id, display_label, created_by, updated_by)
            SELECT ?, ?, d.id, ?, ?, ?
            FROM configuration_service.global_indicator_detail d
            JOIN configuration_service.global_indicator g ON g.id = d.indicator_id
            WHERE g.indicator_code = ? AND d.detail_code = ? AND g.tenant_override
              AND g.is_active AND g.deleted_at IS NULL AND d.is_active
              AND NOT d.is_deprecated AND d.deleted_at IS NULL AND (? OR NOT d.demo_only)
            ON CONFLICT (tenant_id, detail_id) DO UPDATE SET display_label = excluded.display_label,
              updated_at = now(), updated_by = excluded.updated_by,
              version = global_indicator_label.version + 1
            """,
            new UuidV7(clock).generate(),
            context.tenant().tenantId(),
            label,
            context.actorId(),
            context.actorId(),
            indicatorCode,
            detailCode,
            includeDemo);
    if (changed == 1) evictAfterCommit(context.tenant().tenantId(), indicatorCode);
    return changed == 1;
  }

  @Override
  public void clearLabel(String indicatorCode, String detailCode) {
    var tenant = PersistenceContext.require().tenant().tenantId();
    int deleted =
        jdbc.update(
            """
            DELETE FROM configuration_service.global_indicator_label l
            USING configuration_service.global_indicator_detail d, configuration_service.global_indicator g
            WHERE l.tenant_id = ? AND l.detail_id = d.id AND d.indicator_id = g.id
              AND g.indicator_code = ? AND d.detail_code = ?
            """,
            tenant,
            indicatorCode,
            detailCode);
    if (deleted > 0) evictAfterCommit(tenant, indicatorCode);
  }

  private void evictAfterCommit(UUID tenant, String indicatorCode) {
    var eviction =
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            synchronized (cache) {
              cache
                  .keySet()
                  .removeIf(key ->
                      key.tenant().equals(tenant) && key.indicatorCode().equals(indicatorCode));
            }
          }
        };
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(eviction);
    } else {
      eviction.afterCommit();
    }
  }

  /** Irreversibly retire a value using a catalog maintenance role. */
  public boolean deprecate(String detailCode) {
    return jdbc.update(
            """
            UPDATE configuration_service.global_indicator_detail
            SET is_deprecated = true, updated_by = ?, updated_at = now(), version = version + 1
            WHERE detail_code = ? AND NOT is_deprecated
            """,
            PersistenceContext.require().actorId(),
            detailCode)
        == 1;
  }

  private record Key(UUID tenant, String indicatorCode, LocalDate date) {}

  private record Snapshot(Instant expires, List<Option> options) {}
}
