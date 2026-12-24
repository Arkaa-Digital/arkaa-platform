package com.arkaa.configuration.adapter.out.persistence;

import com.arkaa.configuration.application.NumberPattern;
import com.arkaa.configuration.application.NumberPattern.Reset;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class NumberSeriesStore {
  /** Series kept per GST registration: gap-free, financial-year, resolved from the facility. */
  private static final Set<String> GST_SERIES = Set.of("INVOICE", "BILL_OF_SUPPLY", "CREDIT_NOTE");

  private static final String UHID = "UHID";
  private final JdbcOperations jdbc;
  private final ConfigurationStore settings;
  private final Clock clock;
  private final UuidV7 ids = new UuidV7();

  public NumberSeriesStore(JdbcOperations jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
    settings = new ConfigurationStore(jdbc);
  }

  /**
   * The owning use case passes its trusted facility and business date in the finalisation
   * transaction.
   */
  public String allocate(
      String code, UUID facility, String facilityCode, LocalDate date, UUID entity) {
    var context = transaction();
    var tenant = context.tenant().tenantId();
    boolean invoice = GST_SERIES.contains(code);
    boolean facilityUhid =
        UHID.equals(code)
            && settings
                .findEffective("cfg:pat.uhid_scope", facility, null, clock.instant())
                .filter(value -> "FACILITY".equals(value.asString("")))
                .isPresent();
    UUID scope = UHID.equals(code) && !facilityUhid ? null : facility;
    var counter = lockSeries(tenant, code, scope, invoice, !facilityUhid);
    var previous =
        jdbc.query(
            """
            SELECT series_id, allocated_value, status FROM configuration_service.number_allocation
            WHERE tenant_id = ? AND series_code = ? AND entity_id = ? FOR UPDATE
            """,
            (row, index) ->
                new Previous(row.getObject(1, UUID.class), row.getString(2), row.getString(3)),
            tenant,
            code,
            entity);
    if (!previous.isEmpty()) {
      var allocated = previous.getFirst();
      if (!allocated.series().equals(counter.id()) || !"USED".equals(allocated.status())) {
        throw new IllegalStateException(
            "Document has a reserved number in another state or series");
      }
      return allocated.number();
    }
    String period = counter.reset().period(date);
    if (period.compareTo(counter.period()) < 0) {
      throw new IllegalArgumentException("The numbering period has already closed");
    }
    long value =
        (counter.period().isEmpty() || period.equals(counter.period())) ? counter.next() : 1;
    String formatted = NumberPattern.render(counter.pattern(), facilityCode, date, value);
    if (invoice && !formatted.matches("[A-Za-z0-9/-]{1,16}")) {
      throw new IllegalArgumentException(
          "Invoice, bill of supply and credit note numbers must be 1 to 16 permitted characters");
    }
    long next = Math.incrementExact(value);
    jdbc.update(
        """
        INSERT INTO configuration_service.number_allocation
          (id, tenant_id, series_id, series_code, period, allocated_value, entity_type, entity_id,
           facility_id, created_by, updated_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        ids.generate(),
        tenant,
        counter.id(),
        code,
        period,
        formatted,
        code,
        entity,
        facility,
        context.actorId(),
        context.actorId());
    jdbc.update(
        """
        UPDATE configuration_service.number_series_master
        SET next_value = ?, current_period = ?, updated_by = ?, updated_at = now(), version = version + 1
        WHERE tenant_id = ? AND id = ?
        """,
        next,
        period,
        context.actorId(),
        tenant,
        counter.id());
    return formatted;
  }

  public boolean voidAllocation(String code, UUID entity, String reason) {
    var context = transaction();
    if (reason == null || reason.isBlank() || reason.length() > 200) {
      throw new IllegalArgumentException("A cancellation reason is required");
    }
    return jdbc.update(
            """
            UPDATE configuration_service.number_allocation
            SET status = 'VOIDED', void_reason = ?, updated_by = ?, updated_at = now(), version = version + 1
            WHERE tenant_id = ? AND series_code = ? AND entity_id = ? AND status = 'USED'
            """,
            reason,
            context.actorId(),
            context.tenant().tenantId(),
            code,
            entity)
        == 1;
  }

  private Counter lockSeries(
      UUID tenant, String code, UUID facility, boolean invoice, boolean tenantFallback) {
    var matches =
        invoice
            ? jdbc.query(
                """
                SELECT s.id, s.pattern, s.next_value, s.reset_rule, s.current_period
                FROM configuration_service.number_series_master s
                JOIN configuration_service.facility_billing_registration f
                  ON f.tenant_id = s.tenant_id AND f.gst_registration = s.gst_registration
                WHERE s.tenant_id = ? AND f.facility_id = ? AND s.series_code = ? AND s.is_active
                FOR UPDATE OF s
                """,
                NumberSeriesStore::counter,
                tenant,
                facility,
                code)
            : jdbc.query(
                """
                SELECT id, pattern, next_value, reset_rule, current_period
                FROM configuration_service.number_series_master
                WHERE tenant_id = ? AND series_code = ? AND is_active
                  AND (facility_id = ? OR (facility_id IS NULL AND ?))
                ORDER BY facility_id NULLS LAST LIMIT 1 FOR UPDATE
                """,
                NumberSeriesStore::counter,
                tenant,
                code,
                facility,
                tenantFallback);
    return matches.stream()
        .findFirst()
        .orElseThrow(
            () -> new IllegalArgumentException("No number series is configured for the scope"));
  }

  private static Counter counter(java.sql.ResultSet row, int index) throws java.sql.SQLException {
    return new Counter(
        row.getObject(1, UUID.class),
        row.getString(2),
        row.getLong(3),
        Reset.valueOf(row.getString(4)),
        row.getString(5));
  }

  private static PersistenceContext transaction() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      throw new IllegalStateException("Number allocation requires a writable business transaction");
    }
    return PersistenceContext.require();
  }

  private record Counter(UUID id, String pattern, long next, Reset reset, String period) {}

  private record Previous(UUID series, String number, String status) {}
}
