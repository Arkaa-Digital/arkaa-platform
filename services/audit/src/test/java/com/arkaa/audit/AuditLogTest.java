package com.arkaa.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.audit.adapter.persistence.AuditIntegrityJob;
import com.arkaa.audit.adapter.persistence.AuditLog;
import com.arkaa.audit.adapter.persistence.AuditPartitionProvisioner;
import com.arkaa.audit.adapter.persistence.AuditStoreConfiguration;
import com.arkaa.audit.application.AuditEvent;
import com.arkaa.audit.application.MissingAuditPartition;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class AuditLogTest {
  @Test
  void capturesOnlyCommittedChanges() {
    var tenant = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var id = UUID.randomUUID();
    for (String schema : List.of("patient_service", "organisation_service", "auth_service")) {
      ServiceMigrations.migrate(database.getDataSource(), schema);
      database.execute("grant usage on schema " + schema + " to audit_runtime");
      database.execute(
          "grant select,delete,update(version) on " + schema + ".audit_pending to audit_runtime");
    }
    database.execute("call audit_service.create_month(date_trunc('month',now())::date)");
    database.update(
        "insert into organisation_service.department_master values(?,?,?,?,'Old')",
        id,
        tenant,
        actor,
        actor);
    database.update("update organisation_service.department_master set name='New' where id=?", id);
    assertThrows(
        DataAccessException.class,
        () -> database.update("update organisation_service.department_master set name=null"));
    database.update(
        """
        insert into patient_service.patient_master(tenant_id,created_by,updated_by,primary_mobile,registration_source)
        select ?,?,?,'private','IMPORT' from generate_series(1,20)
        """,
        tenant,
        actor,
        actor);
    database.update(
        "update patient_service.patient_master set primary_mobile='replacement' where id=(select id from patient_service.patient_master limit 1)");
    assertEquals(
        0,
        database.queryForObject(
            "select count(*) from patient_service.audit_pending p where p::text like '%private%' or p::text like '%replacement%'",
            Integer.class));
    database.update(
        """
        insert into auth_service.audit_log(tenant_id,created_by,entity_id,entity_type,action,after_value)
        values(?,?,?,'IDENTITY_PROVIDER','PROVIDER_CREATED','{"secret":"private"}')
        """,
        tenant,
        actor,
        id);
    inTenant(
        tenant,
        actor,
        () -> {
          var relay =
              new com.arkaa.audit.adapter.persistence.AuditRelay(runtime, new AuditLog(runtime));
          for (String schema : List.of("patient_service", "organisation_service", "auth_service"))
            relay.drain(schema);
          assertEquals(
              24,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log", Integer.class));
          assertEquals(
              20,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log where action='CREATE' and after_json->>'_source'='IMPORT'",
                  Integer.class));
          assertEquals(
              1,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log where module_code='TEN' and entity_type='DEPARTMENT' and before_json->>'name'='Old' and after_json->>'name'='New'",
                  Integer.class));
          assertEquals(
              1,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log where entity_type='PATIENT' and action='UPDATE' and after_json->>'primary_mobile'='changed'",
                  Integer.class));
          assertEquals(
              1,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log where entity_type='IDENTITY_PROVIDER' and after_json::text not like '%private%'",
                  Integer.class));
        });
    assertEquals(
        1, database.queryForObject("select count(*) from auth_service.audit_log", Integer.class));
  }

  @Test
  void rejectsExportRowData() {
    var json = new tools.jackson.databind.json.JsonMapper();
    assertThrows(
        tools.jackson.core.JacksonException.class,
        () ->
            json.readValue(
                """
                {"screenId":"TEN.ORG","moduleCode":"TEN","entityType":"FACILITY","scope":"PAGE",
                 "filters":{},"rowCount":1,"format":"CSV","rows":[{}]}
                """,
                AuditQueries.Export.class));
  }

  @Test
  void exportStoresOnlyApprovedMetadata() {
    var tenant = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var scope =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(tenant),
            new com.arkaa.kernel.domain.FacilityContext(UUID.randomUUID()),
            actor,
            null,
            Map.of("TEN.ORG.EXPORT", com.arkaa.platform.security.RequestDataScope.Scope.FACILITY));
    var api = new AuditQueries(runtime, new AuditLog(runtime), (t, u) -> "Editor", () -> scope);
    database.execute("call audit_service.create_month(date_trunc('month', now())::date)");
    inTenant(
        tenant,
        actor,
        () -> {
          var result =
              api.export(
                  new AuditQueries.Export(
                      "TEN.ORG",
                      "TEN",
                      "DEPARTMENT",
                      "PAGE",
                      Map.of("search", "private", "active", true),
                      null,
                      50000,
                      "CSV"));
          var data =
              runtime.queryForObject(
                  "select after_json::text from audit_service.audit_log where id=?",
                  String.class,
                  result.get("exportId"));
          assertTrue(data.contains("active"));
          assertFalse(data.contains("private"));
        });
  }

  @Test
  void exportCheckPassesOnlyForTheRegisteringUserEntityTypeTenantAndWindow() {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var registrant =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(tenant),
            new com.arkaa.kernel.domain.FacilityContext(facility),
            actor,
            null,
            Map.of(
                "PAT.PATIENT.EXPORT", com.arkaa.platform.security.RequestDataScope.Scope.TENANT));
    var service =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(tenant),
            new com.arkaa.kernel.domain.FacilityContext(facility),
            UUID.randomUUID(),
            null,
            Map.of("AUD.EXPORT.CHECK", com.arkaa.platform.security.RequestDataScope.Scope.TENANT));
    var noGrant =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(tenant),
            new com.arkaa.kernel.domain.FacilityContext(facility),
            UUID.randomUUID(),
            null,
            Map.of());
    var now = Instant.now();
    database.execute("call audit_service.create_month(date_trunc('month', now())::date)");
    var log = new AuditLog(runtime);
    var registered = new java.util.concurrent.atomic.AtomicReference<UUID>();
    inTenant(
        tenant,
        actor,
        () ->
            registered.set(
                new AuditQueries(
                        runtime,
                        log,
                        (t, u) -> "Editor",
                        () -> registrant,
                        java.util.Optional::empty,
                        java.time.Clock.fixed(now, ZoneOffset.UTC))
                    .export(
                        new AuditQueries.Export(
                            "PAT.S02",
                            "PAT",
                            "PATIENT",
                            "ALL_MATCHING",
                            Map.of(),
                            null,
                            1234,
                            "CSV"))
                    .get("exportId")));
    var exportId = registered.get();
    java.util.function.BiFunction<
            java.util.function.Supplier<com.arkaa.platform.security.RequestDataScope>,
            Instant,
            AuditQueries>
        checker =
            (scope, at) ->
                new AuditQueries(
                    runtime,
                    log,
                    (t, u) -> "Editor",
                    scope,
                    () -> java.util.Optional.of("patient-service"),
                    java.time.Clock.fixed(at, ZoneOffset.UTC));
    var minute = java.time.Duration.ofMinutes(1);
    inTenant(
        tenant,
        actor,
        () -> {
          checker
              .apply(() -> service, now.plus(minute.multipliedBy(14)))
              .checkExport(exportId, new AuditQueries.ExportCheck(actor, "PATIENT"));
          assertForbidden(
              () ->
                  checker
                      .apply(() -> service, now)
                      .checkExport(
                          exportId, new AuditQueries.ExportCheck(UUID.randomUUID(), "PATIENT")));
          assertForbidden(
              () ->
                  checker
                      .apply(() -> service, now)
                      .checkExport(exportId, new AuditQueries.ExportCheck(actor, "DEPARTMENT")));
          assertForbidden(
              () ->
                  checker
                      .apply(() -> service, now)
                      .checkExport(
                          UUID.randomUUID(), new AuditQueries.ExportCheck(actor, "PATIENT")));
          assertForbidden(
              () ->
                  checker
                      .apply(() -> service, now.plus(minute.multipliedBy(15)))
                      .checkExport(exportId, new AuditQueries.ExportCheck(actor, "PATIENT")));
          assertForbidden(
              () ->
                  checker
                      .apply(() -> noGrant, now)
                      .checkExport(exportId, new AuditQueries.ExportCheck(actor, "PATIENT")));
          assertForbidden(
              () ->
                  new AuditQueries(
                          runtime,
                          log,
                          (t, u) -> "Editor",
                          () -> service,
                          java.util.Optional::empty,
                          java.time.Clock.fixed(now, ZoneOffset.UTC))
                      .checkExport(exportId, new AuditQueries.ExportCheck(actor, "PATIENT")));
        });
    var otherTenant = UUID.randomUUID();
    var elsewhere =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(otherTenant),
            new com.arkaa.kernel.domain.FacilityContext(facility),
            UUID.randomUUID(),
            null,
            Map.of("AUD.EXPORT.CHECK", com.arkaa.platform.security.RequestDataScope.Scope.TENANT));
    inTenant(
        otherTenant,
        actor,
        () ->
            assertForbidden(
                () ->
                    checker
                        .apply(() -> elsewhere, now)
                        .checkExport(exportId, new AuditQueries.ExportCheck(actor, "PATIENT"))));
  }

  @Test
  void exportCheckRejectsAMalformedRequest() {
    var scope =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(UUID.randomUUID()),
            new com.arkaa.kernel.domain.FacilityContext(UUID.randomUUID()),
            UUID.randomUUID(),
            null,
            Map.of("AUD.EXPORT.CHECK", com.arkaa.platform.security.RequestDataScope.Scope.TENANT));
    var api =
        new AuditQueries(
            runtime,
            new AuditLog(runtime),
            (t, u) -> "Editor",
            () -> scope,
            () -> java.util.Optional.of("patient-service"),
            java.time.Clock.systemUTC());
    var id = UUID.randomUUID();
    assertEquals(
        400,
        assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> api.checkExport(id, new AuditQueries.ExportCheck(null, "PATIENT")))
            .getStatusCode()
            .value());
    assertEquals(
        400,
        assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () ->
                    api.checkExport(
                        id, new AuditQueries.ExportCheck(UUID.randomUUID(), "x".repeat(61))))
            .getStatusCode()
            .value());
  }

  private static void assertForbidden(org.junit.jupiter.api.function.Executable call) {
    assertEquals(
        403,
        assertThrows(org.springframework.web.server.ResponseStatusException.class, call)
            .getStatusCode()
            .value());
  }

  @Test
  void visibleHistoryAndSearch() {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var record = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var other = UUID.randomUUID();
    var log = new AuditLog(runtime);
    var scope =
        new com.arkaa.platform.security.RequestDataScope(
            new TenantContext(tenant),
            new com.arkaa.kernel.domain.FacilityContext(facility),
            actor,
            null,
            Map.of(
                "TEN.ORG.VIEW",
                com.arkaa.platform.security.RequestDataScope.Scope.TENANT,
                "AUD.LOG.VIEW",
                com.arkaa.platform.security.RequestDataScope.Scope.TENANT));
    var api =
        new AuditQueries(
            runtime, log, (t, u) -> u.equals(actor) ? "Editor" : "Creator", () -> scope);
    inTenant(
        tenant,
        actor,
        () -> {
          var time = Instant.parse("2026-11-04T00:00:00Z");
          log.append(
              new AuditEvent(
                  UUID.randomUUID(),
                  tenant,
                  other,
                  time,
                  "TEN",
                  "DEPARTMENT",
                  record,
                  "CREATE",
                  Map.of(),
                  Map.of("name", "Old"),
                  null));
          log.append(
              new AuditEvent(
                  UUID.randomUUID(),
                  tenant,
                  actor,
                  time.plusSeconds(1),
                  "TEN",
                  "DEPARTMENT",
                  record,
                  "UPDATE",
                  Map.of("name", "Old", "mobile", "changed"),
                  Map.of("name", "New", "mobile", "changed"),
                  null));
          var items = api.history("DEPARTMENT", record, null).items();
          assertEquals(2, items.size());
          assertEquals("Editor", items.getFirst().actor().displayName());
          assertEquals("Creator", items.getLast().actor().displayName());
          assertTrue(
              items
                  .getFirst()
                  .changes()
                  .contains(
                      Map.of(
                          "field", "name", "label", "Name", "before", "Old", "after", "New",
                          "masked", false)));
          assertTrue(
              items
                  .getFirst()
                  .changes()
                  .contains(Map.of("field", "mobile", "label", "Mobile", "masked", true)));
          var start = java.time.LocalDate.of(2026, 11, 1);
          var invalid =
              assertThrows(
                  org.springframework.web.server.ResponseStatusException.class,
                  () -> api.events(start, start.plusDays(120), null, null, null, null, null, null));
          assertEquals(400, invalid.getStatusCode().value());
          assertEquals("to", invalid.getReason());
          var denied =
              assertThrows(
                  org.springframework.web.server.ResponseStatusException.class,
                  () ->
                      api.export(
                          new AuditQueries.Export(
                              "TEN.ORG", "TEN", "DEPARTMENT", "PAGE", Map.of(), 1, null, "CSV")));
          assertEquals(403, denied.getStatusCode().value());
          assertEquals(
              2,
              api.events(start, start.plusDays(7), null, null, null, null, null, null)
                  .items()
                  .size());
        });
    inTenant(
        other,
        actor,
        () -> {
          var hidden =
              assertThrows(
                  org.springframework.web.server.ResponseStatusException.class,
                  () -> api.history("DEPARTMENT", record, null));
          assertEquals(404, hidden.getStatusCode().value());
        });
    database.update(
        """
        insert into audit_service.audit_log
          (id, tenant_id, occurred_at, actor_user_id, actor_type, action, module_code, entity_type, entity_id, created_by)
        select gen_random_uuid(), ?, timestamp '2026-11-05' + i * interval '1 second', ?, 'USER', 'CREATE', 'TEN', 'DEPARTMENT', ?, ?
        from generate_series(1,10000) i
        """,
        tenant,
        actor,
        record,
        actor);
    inTenant(
        tenant,
        actor,
        () -> {
          var start = System.nanoTime();
          var page = api.history("DEPARTMENT", record, null);
          assertTrue(System.nanoTime() - start < 200_000_000);
          assertEquals(50, page.items().size());
          assertTrue(
              api.history("DEPARTMENT", record, page.nextCursor())
                  .items()
                  .getFirst()
                  .occurredAt()
                  .isBefore(page.items().getLast().occurredAt()));
        });
  }

  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  static JdbcTemplate database;
  static JdbcTemplate runtime;
  static TransactionTemplate transactions;

  @BeforeAll
  static void migrate() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "audit_service");
    database = new JdbcTemplate(source);
    database.execute("create role audit_runtime login password 'audit-fixture'");
    database.execute("grant usage on schema audit_service to audit_runtime");
    database.execute("grant select, insert on audit_service.audit_log to audit_runtime");
    database.execute(
        "grant usage on sequence audit_service.sq_audit_log__chain_position to audit_runtime");
    var roleSource = new PGSimpleDataSource();
    roleSource.setURL(DATABASE.getJdbcUrl());
    roleSource.setUser("audit_runtime");
    roleSource.setPassword("audit-fixture");
    runtime = new JdbcTemplate(roleSource);
    transactions = new TransactionTemplate(new JdbcTransactionManager(roleSource));
    database.execute("call audit_service.create_month(date '2026-11-01')");
    database.execute("call audit_service.create_month(date '2026-12-01')");
  }

  @Test
  void chainsAcrossMonthsAndDetectsTampering() {
    var tenant = UUID.randomUUID();
    append(tenant, "2026-11-30T23:59:00Z");
    append(tenant, "2026-12-01T00:01:00Z");
    assertEquals(
        2L,
        database.queryForObject(
            "select count(distinct tableoid) from audit_service.audit_log where tenant_id = ?",
            Long.class,
            tenant));
    assertEquals(0, brokenRows(tenant));
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () -> database.update("update audit_service.audit_log set entity_type = 'modified'"));
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () -> database.update("truncate audit_service.audit_log"));
    alterStorage(tenant);
    assertEquals(2, brokenRows(tenant));
  }

  @Test
  void runtimeRoleCannotSeeOrModifyOtherTenantRecords() {
    var tenant = UUID.randomUUID();
    var other = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var log = new AuditLog(runtime);
    var own = event(tenant, actor);
    var foreign = event(other, actor);
    inTenant(tenant, actor, () -> log.append(own));
    inTenant(other, actor, () -> log.append(foreign));
    alterStorage(other);
    assertEquals(1, brokenRows(other));
    inTenant(
        tenant,
        actor,
        () -> {
          assertEquals(
              1,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log", Integer.class));
          assertEquals(
              0,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log where tenant_id = ?",
                  Integer.class,
                  other));
          assertEquals(
              0, runtime.queryForList("select id from audit_service.broken_rows(?)", other).size());
          assertEquals(
              "192.0.2.1",
              runtime.queryForObject(
                  "select host(ip_address) from audit_service.audit_log where id = ?",
                  String.class,
                  own.id()));
          assertThrows(IllegalArgumentException.class, () -> log.append(foreign));
        });
    assertThrows(
        DataAccessException.class,
        () ->
            inTenant(
                tenant,
                actor,
                () -> runtime.update("update audit_service.audit_log set reason = 'altered'")));
    assertThrows(
        DataAccessException.class,
        () -> inTenant(tenant, actor, () -> runtime.update("delete from audit_service.audit_log")));
  }

  @Test
  void concurrentAppendsKeepOneChainAndIgnoreReplay() throws Exception {
    var tenant = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var log = new AuditLog(runtime);
    var first = event(tenant, actor);
    var second = event(tenant, actor);
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      var one = threads.submit(() -> inTenant(tenant, actor, () -> log.append(first)));
      var two = threads.submit(() -> inTenant(tenant, actor, () -> log.append(second)));
      one.get(10, TimeUnit.SECONDS);
      two.get(10, TimeUnit.SECONDS);
    }
    inTenant(
        tenant,
        actor,
        () -> {
          log.append(first);
          assertEquals(
              2,
              runtime.queryForObject(
                  "select count(*) from audit_service.audit_log", Integer.class));
          assertEquals(0, log.brokenRows().size());
        });
  }

  @Test
  void partitionScheduleIsOptInAndUsesMigrationCredentials() {
    try (var defaultContext = auditContext(false)) {
      assertFalse(partitionScheduled(defaultContext));
      assertTrue(defaultContext.getBeansOfType(AuditPartitionProvisioner.class).isEmpty());
    }
    try (var enabled = auditContext(true)) {
      assertTrue(partitionScheduled(enabled));
      var task = enabled.getBean(AuditPartitionProvisioner.class);
      task.provision();
      task.provision();
      var current = YearMonth.now(ZoneOffset.UTC);
      for (int offset = 0; offset <= 12; offset++) {
        String month = current.plusMonths(offset).toString().replace('-', '_');
        assertEquals(
            Boolean.TRUE,
            database.queryForObject(
                "select to_regclass(?) is not null",
                Boolean.class,
                "audit_service.audit_log_" + month));
      }
    }
  }

  @Test
  void missingPartitionReportsTheUtcMonthAndDoesNotMaskOtherCheckViolations() {
    var tenant = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var log = new AuditLog(runtime);
    var missing =
        new AuditEvent(
            UUID.randomUUID(),
            tenant,
            actor,
            Instant.parse("2099-02-01T00:00:00Z"),
            "PAT",
            "registration",
            UUID.randomUUID(),
            "VIEW",
            Map.of(),
            Map.of(),
            "Synthetic example");
    var failure =
        assertThrows(
            MissingAuditPartition.class, () -> inTenant(tenant, actor, () -> log.append(missing)));
    assertEquals(YearMonth.of(2099, 2), failure.month());
    assertTrue(failure.getMessage().contains("2099-02"));

    var invalid =
        new AuditEvent(
            UUID.randomUUID(),
            tenant,
            actor,
            Instant.parse("2026-12-01T00:00:00Z"),
            "PAT",
            "registration",
            UUID.randomUUID(),
            "INVALID",
            Map.of(),
            Map.of(),
            "Synthetic example");
    assertThrows(
        DataAccessException.class, () -> inTenant(tenant, actor, () -> log.append(invalid)));
  }

  private static boolean partitionScheduled(AnnotationConfigApplicationContext context) {
    return context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks().stream()
        .anyMatch(task -> task.toString().contains("AuditPartitionProvisioner.provision"));
  }

  private static AnnotationConfigApplicationContext auditContext(boolean enabled) {
    var context = new AnnotationConfigApplicationContext();
    context.register(AuditStoreConfiguration.class);
    context.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(runtime.getDataSource()));
    context.registerBean(
        AuditIntegrityJob.Scope.class,
        () ->
            new AuditIntegrityJob.Scope() {
              public Iterable<TenantContext> tenants() {
                return List.of();
              }

              public UUID actorId() {
                return new UUID(0, 1);
              }

              public void chainBroken(TenantContext tenant, List<UUID> brokenRows) {}
            });
    if (enabled) {
      context
          .getEnvironment()
          .getPropertySources()
          .addFirst(
              new org.springframework.core.env.MapPropertySource(
                  "enabled", Map.of("arkaa.audit.partition-provisioner.enabled", true)));
      context.registerBean(
          "auditPartitionMigrationDataSource", DataSource.class, database::getDataSource);
    }
    context.refresh();
    return context;
  }

  private static AuditEvent event(UUID tenant, UUID actor) {
    return new AuditEvent(
        UUID.randomUUID(),
        tenant,
        actor,
        Instant.parse("2026-12-01T00:00:00Z"),
        "PAT",
        "registration",
        UUID.randomUUID(),
        "VIEW",
        Map.of(),
        Map.of(),
        "Clinical review",
        new AuditEvent.Details(
            AuditEvent.ActorType.SUPPORT,
            UUID.randomUUID(),
            UUID.randomUUID(),
            "192.0.2.1",
            "fixture",
            "synthetic-trace"));
  }

  private static void inTenant(UUID tenant, UUID actor, Runnable action) {
    PersistenceContext.run(
        new TenantContext(tenant),
        actor,
        () ->
            transactions.executeWithoutResult(status -> {
              runtime.queryForObject(
                  "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
              action.run();
            }));
  }

  private static void alterStorage(UUID tenant) {
    database.execute(
        (org.springframework.jdbc.core.ConnectionCallback<Void>)
            connection -> {
              try (var statement = connection.createStatement()) {
                statement.execute("set session_replication_role = replica");
                try (var alter =
                    connection.prepareStatement(
                        "update audit_service.audit_log set entity_type = 'modified' where tenant_id = ?")) {
                  alter.setObject(1, tenant);
                  alter.executeUpdate();
                }
                statement.execute("reset session_replication_role");
              }
              return null;
            });
  }

  private static void append(UUID tenant, String timestamp) {
    var actor = UUID.randomUUID();
    database.update(
        """
        insert into audit_service.audit_log
          (id, tenant_id, occurred_at, actor_user_id, actor_type, action, module_code, entity_type, created_by)
        values (?, ?, cast(? as timestamptz), ?, 'USER', 'UPDATE', 'PAT', 'registration', ?)
        """,
        UUID.randomUUID(),
        tenant,
        timestamp,
        actor,
        actor);
  }

  private static int brokenRows(UUID tenant) {
    return database.queryForList("select * from audit_service.broken_rows(?)", tenant).size();
  }
}
