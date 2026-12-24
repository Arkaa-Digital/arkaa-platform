package com.arkaa.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.configuration.adapter.out.persistence.NumberSeriesStore;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class NumberSeriesTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final PGSimpleDataSource SOURCE = new PGSimpleDataSource();
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();
  private static final UUID FACILITY_A = UUID.randomUUID();
  private static final UUID FACILITY_B = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final LocalDate DATE = LocalDate.of(2026, 3, 31);
  private static JdbcTemplate jdbc;
  private static NumberSeriesStore series;
  private static TransactionTemplate transactions;

  @BeforeAll
  static void configure() {
    SOURCE.setURL(DATABASE.getJdbcUrl());
    SOURCE.setUser(DATABASE.getUsername());
    SOURCE.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(SOURCE, "configuration_service");
    jdbc = new JdbcTemplate(SOURCE);
    series =
        new NumberSeriesStore(
            jdbc, Clock.fixed(Instant.parse("2026-03-31T00:00:00Z"), ZoneOffset.UTC));
    transactions = new TransactionTemplate(new DataSourceTransactionManager(SOURCE));
    jdbc.execute("create role number_runtime");
    jdbc.execute("grant usage on schema configuration_service to number_runtime");
    jdbc.execute("grant select on all tables in schema configuration_service to number_runtime");
    jdbc.execute("grant update on configuration_service.number_series_master to number_runtime");
    jdbc.execute(
        "grant insert, update on configuration_service.number_allocation to number_runtime");
    seed(TENANT, null, "INVOICE", "INV-{FY}-{SEQ:4}", "FINANCIAL_YEAR", "00XXXXX0000X0Z0");
    seed(TENANT, null, "UHID", "UH-{FAC}-{SEQ:3}", "NEVER", null);
    seed(TENANT, FACILITY_A, "UHID", "LOCAL-{FAC}-{SEQ:3}", "NEVER", null);
    seed(TENANT, FACILITY_A, "IP_ADMISSION", "IP-{FAC}-{MM}-{SEQ:3}", "MONTHLY", null);
    for (var id : new UUID[] {FACILITY_A, FACILITY_B}) {
      jdbc.update(
          """
          insert into configuration_service.facility_billing_registration
            (id, tenant_id, facility_id, gst_registration, created_by, updated_by)
          values (?, ?, ?, '00XXXXX0000X0Z0', ?, ?)
          """,
          UUID.randomUUID(),
          TENANT,
          id,
          ACTOR,
          ACTOR);
    }
  }

  @Test
  void allocatesParallelInvoicesWithoutGapsAndRetainsVoids() throws Exception {
    var work =
        IntStream.range(0, 1000)
            .mapToObj(index ->
                (Callable<String>)
                    () ->
                        transaction(
                            TENANT,
                            status ->
                                series.allocate(
                                    "INVOICE",
                                    index % 2 == 0 ? FACILITY_A : FACILITY_B,
                                    "FAC",
                                    DATE,
                                    UUID.randomUUID())))
            .toList();
    try (var pool = Executors.newFixedThreadPool(24)) {
      var ids = new HashSet<Integer>();
      for (var future : pool.invokeAll(work)) {
        String number = future.get();
        assertEquals("INV-2526-", number.substring(0, 9));
        ids.add(Integer.parseInt(number.substring(9)));
      }
      assertEquals(
          IntStream.rangeClosed(1, 1000).boxed().collect(java.util.stream.Collectors.toSet()), ids);
    }
    var entity = UUID.randomUUID();
    assertEquals(
        "INV-2526-1001",
        transaction(
            TENANT,
            status -> {
              status.setRollbackOnly();
              return series.allocate("INVOICE", FACILITY_A, "FAC", DATE, entity);
            }));
    assertEquals(
        "INV-2526-1001",
        transaction(TENANT, status -> series.allocate("INVOICE", FACILITY_B, "FAC", DATE, entity)));
    assertEquals(
        "INV-2526-1001",
        transaction(TENANT, status -> series.allocate("INVOICE", FACILITY_A, "FAC", DATE, entity)));
    assertEquals(
        FACILITY_B,
        transaction(
            TENANT,
            status -> {
              series.voidAllocation("INVOICE", entity, "Sample cancellation");
              return jdbc.queryForObject(
                  "select facility_id from configuration_service.number_allocation where entity_id = ?",
                  UUID.class,
                  entity);
            }));
    assertThrows(
        IllegalStateException.class,
        () ->
            transaction(
                TENANT, status -> series.allocate("INVOICE", FACILITY_A, "FAC", DATE, entity)));
    assertEquals(
        "INV-2526-1002",
        transaction(
            TENANT,
            status -> series.allocate("INVOICE", FACILITY_A, "FAC", DATE, UUID.randomUUID())));
    assertEquals(
        "INV-2627-0001",
        transaction(
            TENANT,
            status ->
                series.allocate(
                    "INVOICE", FACILITY_B, "FAC", DATE.plusDays(1), UUID.randomUUID())));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            transaction(
                OTHER,
                status -> series.allocate("INVOICE", FACILITY_A, "FAC", DATE, UUID.randomUUID())));
    assertThrows(
        DuplicateKeyException.class,
        () ->
            seed(OTHER, null, "INVOICE", "INV-{FY}-{SEQ:4}", "FINANCIAL_YEAR", "00XXXXX0000X0Z0"));
  }

  @Test
  void resolvesTenantWideAndFacilitySeriesAndResetsByMonth() {
    assertEquals(
        "UH-A-001",
        transaction(
            TENANT, status -> series.allocate("UHID", FACILITY_A, "A", DATE, UUID.randomUUID())));
    assertEquals(
        "UH-B-002",
        transaction(
            TENANT, status -> series.allocate("UHID", FACILITY_B, "B", DATE, UUID.randomUUID())));
    assertEquals(
        "IP-A-03-001",
        transaction(
            TENANT,
            status -> series.allocate("IP_ADMISSION", FACILITY_A, "A", DATE, UUID.randomUUID())));
    assertEquals(
        "IP-A-04-001",
        transaction(
            TENANT,
            status ->
                series.allocate(
                    "IP_ADMISSION", FACILITY_A, "A", DATE.plusDays(1), UUID.randomUUID())));
  }

  @Test
  void neverReusesIdentifiersWhenPatternsOmitTheResetPeriod() {
    seed(OTHER, null, "UHID", "UH-{SEQ:3}", "YEARLY", null);
    assertEquals(
        "UH-001",
        transaction(
            OTHER, status -> series.allocate("UHID", FACILITY_A, "A", DATE, UUID.randomUUID())));
    assertThrows(
        DuplicateKeyException.class,
        () ->
            transaction(
                OTHER,
                status ->
                    series.allocate(
                        "UHID", FACILITY_A, "A", DATE.plusYears(1), UUID.randomUUID())));
    seed(OTHER, FACILITY_A, "IP_ADMISSION", "IP-{SEQ:3}", "MONTHLY", null);
    assertEquals(
        "IP-001",
        transaction(
            OTHER,
            status -> series.allocate("IP_ADMISSION", FACILITY_A, "A", DATE, UUID.randomUUID())));
    assertThrows(
        DuplicateKeyException.class,
        () ->
            transaction(
                OTHER,
                status ->
                    series.allocate(
                        "IP_ADMISSION", FACILITY_A, "A", DATE.plusDays(1), UUID.randomUUID())));
  }

  @Test
  void usesAFacilityUhidOnlyWhenConfigured() {
    jdbc.update(
        """
        INSERT INTO configuration_service.config_key_master
          (id, tenant_id, is_shared, config_key, module_code, data_type, default_value, scope_levels, description, created_by, updated_by)
        VALUES (?, '00000000-0000-0000-0000-000000000001', true, 'cfg:pat.uhid_scope', 'PAT', 'ENUM', '"TENANT"', '{TENANT}', 'UHID scope', ?, ?)
        """,
        UUID.randomUUID(),
        ACTOR,
        ACTOR);
    try {
      jdbc.update(
          """
          INSERT INTO configuration_service.config_value
            (id, tenant_id, config_key, scope_level, value, effective_from, created_by, updated_by)
          VALUES (?, ?, 'cfg:pat.uhid_scope', 'TENANT', '"FACILITY"', '2026-03-30T00:00:00Z', ?, ?)
          """,
          UUID.randomUUID(),
          TENANT,
          ACTOR,
          ACTOR);
      assertEquals(
          "LOCAL-A-001",
          transaction(
              TENANT, status -> series.allocate("UHID", FACILITY_A, "A", DATE, UUID.randomUUID())));
      assertThrows(
          IllegalArgumentException.class,
          () ->
              transaction(
                  TENANT,
                  status -> series.allocate("UHID", FACILITY_B, "B", DATE, UUID.randomUUID())));
    } finally {
      jdbc.update(
          "DELETE FROM configuration_service.config_value WHERE config_key = 'cfg:pat.uhid_scope'");
      jdbc.update(
          "DELETE FROM configuration_service.config_key_master WHERE config_key = 'cfg:pat.uhid_scope'");
    }
  }

  @Test
  void keepsBillOfSupplyAndCreditNoteSeriesPerGstRegistration() {
    String gst = "11XXXXX1111X1Z1";
    var facility = UUID.randomUUID();
    assertThrows(
        DataIntegrityViolationException.class,
        () -> seed(TENANT, null, "BILL_OF_SUPPLY", "BOS/{FY}/{SEQ:4}", "FINANCIAL_YEAR", gst));
    seed(TENANT, null, "INVOICE", "INV/{FY}/{SEQ:4}", "FINANCIAL_YEAR", gst);
    seed(TENANT, null, "BILL_OF_SUPPLY", "BOS/{FY}/{SEQ:4}", "FINANCIAL_YEAR", gst);
    seed(TENANT, null, "CREDIT_NOTE", "CN/{FY}/{SEQ:6}", "FINANCIAL_YEAR", gst);
    assertThrows(
        DataIntegrityViolationException.class,
        () -> seed(OTHER, null, "INVOICE", "INV/{FY}/{SEQ:4}", "FINANCIAL_YEAR", gst));
    assertThrows(
        DataIntegrityViolationException.class,
        () -> seed(TENANT, null, "CREDIT_NOTE", "CN/{FY}/{SEQ:4}", "FINANCIAL_YEAR", null));
    assertThrows(
        DataIntegrityViolationException.class,
        () -> seed(OTHER, null, "CREDIT_NOTE", "CN/{FY}/{SEQ:4}", "YEARLY", "22XXXXX2222X2Z2"));
    jdbc.update(
        """
        insert into configuration_service.facility_billing_registration
          (id, tenant_id, facility_id, gst_registration, created_by, updated_by)
        values (?, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        TENANT,
        facility,
        gst,
        ACTOR,
        ACTOR);
    assertEquals(
        "BOS/2526/0001",
        transaction(
            TENANT,
            status -> series.allocate("BILL_OF_SUPPLY", facility, "F", DATE, UUID.randomUUID())));
    assertEquals(
        "CN/2526/000001",
        transaction(
            TENANT,
            status -> series.allocate("CREDIT_NOTE", facility, "F", DATE, UUID.randomUUID())));
    assertEquals(
        "INV/2526/0001",
        transaction(
            TENANT, status -> series.allocate("INVOICE", facility, "F", DATE, UUID.randomUUID())));
    assertEquals(
        "BOS/2526/0002",
        transaction(
            TENANT,
            status -> series.allocate("BILL_OF_SUPPLY", facility, "F", DATE, UUID.randomUUID())));
  }

  @Test
  void refusesGstDocumentNumbersLongerThanSixteenCharacters() {
    String gst = "33XXXXX3333X3Z3";
    var facility = UUID.randomUUID();
    seed(TENANT, null, "INVOICE", "INV/{FY}/{SEQ:4}", "FINANCIAL_YEAR", gst);
    seed(TENANT, null, "CREDIT_NOTE", "CREDIT-NOTE/{FY}/{SEQ:6}", "FINANCIAL_YEAR", gst);
    jdbc.update(
        """
        insert into configuration_service.facility_billing_registration
          (id, tenant_id, facility_id, gst_registration, created_by, updated_by)
        values (?, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        TENANT,
        facility,
        gst,
        ACTOR,
        ACTOR);
    assertThrows(
        IllegalArgumentException.class,
        () ->
            transaction(
                TENANT,
                status -> series.allocate("CREDIT_NOTE", facility, "F", DATE, UUID.randomUUID())));
  }

  @Test
  void requiresAnActiveTransaction() {
    assertThrows(
        IllegalStateException.class,
        () -> series.allocate("INVOICE", FACILITY_A, "A", DATE, UUID.randomUUID()));
  }

  private static <T> T transaction(UUID tenant, Function<TransactionStatus, T> action) {
    return PersistenceContext.call(
        new TenantContext(tenant),
        ACTOR,
        () ->
            transactions.execute(status -> {
              jdbc.execute("set local role number_runtime");
              jdbc.queryForObject(
                  "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
              return action.apply(status);
            }));
  }

  private static void seed(
      UUID tenant, UUID facility, String code, String pattern, String reset, String gst) {
    jdbc.update(
        """
        insert into configuration_service.number_series_master
          (id, tenant_id, facility_id, series_code, pattern, reset_rule, gap_free, gst_registration,
           created_by, updated_by)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        tenant,
        facility,
        code,
        pattern,
        reset,
        gst != null,
        gst,
        ACTOR,
        ACTOR);
  }
}
