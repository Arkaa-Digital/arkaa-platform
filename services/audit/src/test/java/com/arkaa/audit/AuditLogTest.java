package com.arkaa.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.audit.adapter.persistence.AuditLog;
import com.arkaa.audit.application.AuditEvent;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class AuditLogTest {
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
    ServiceMigrations.migrate(source, "auditservice");
    database = new JdbcTemplate(source);
    database.execute("create role audit_runtime login password 'audit-fixture'");
    database.execute("grant usage on schema auditservice to audit_runtime");
    database.execute("grant select, insert on auditservice.audit_log to audit_runtime");
    database.execute("grant usage on sequence auditservice.audit_chain_position to audit_runtime");
    var roleSource = new PGSimpleDataSource();
    roleSource.setURL(DATABASE.getJdbcUrl());
    roleSource.setUser("audit_runtime");
    roleSource.setPassword("audit-fixture");
    runtime = new JdbcTemplate(roleSource);
    transactions = new TransactionTemplate(new JdbcTransactionManager(roleSource));
    database.execute("call auditservice.create_month(date '2026-11-01')");
    database.execute("call auditservice.create_month(date '2026-12-01')");
  }

  @Test
  void chainsAcrossMonthsAndDetectsTampering() {
    var tenant = UUID.randomUUID();
    append(tenant, "2026-11-30T23:59:00Z");
    append(tenant, "2026-12-01T00:01:00Z");
    assertEquals(
        2L,
        database.queryForObject(
            "select count(distinct tableoid) from auditservice.audit_log where tenant_id = ?",
            Long.class,
            tenant));
    assertEquals(0, brokenRows(tenant));
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () -> database.update("update auditservice.audit_log set entity_type = 'modified'"));
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () -> database.update("truncate auditservice.audit_log"));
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
              runtime.queryForObject("select count(*) from auditservice.audit_log", Integer.class));
          assertEquals(
              0,
              runtime.queryForObject(
                  "select count(*) from auditservice.audit_log where tenant_id = ?",
                  Integer.class,
                  other));
          assertEquals(
              0, runtime.queryForList("select id from auditservice.broken_rows(?)", other).size());
          assertEquals(
              "192.0.2.1",
              runtime.queryForObject(
                  "select host(ip_address) from auditservice.audit_log where id = ?",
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
                () -> runtime.update("update auditservice.audit_log set reason = 'altered'")));
    assertThrows(
        DataAccessException.class,
        () -> inTenant(tenant, actor, () -> runtime.update("delete from auditservice.audit_log")));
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
              runtime.queryForObject("select count(*) from auditservice.audit_log", Integer.class));
          assertEquals(0, log.brokenRows().size());
        });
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
                        "update auditservice.audit_log set entity_type = 'modified' where tenant_id = ?")) {
                  alter.setObject(1, tenant);
                  alter.executeUpdate();
                }
                statement.execute("reset session_replication_role");
              }
              return null;
            });
  }

  private static void append(UUID tenant, String timestamp) {
    database.update(
        """
        insert into auditservice.audit_log
          (id, tenant_id, occurred_at, actor_user_id, actor_type, action, module_code, entity_type)
        values (?, ?, cast(? as timestamptz), ?, 'USER', 'UPDATE', 'PAT', 'registration')
        """,
        UUID.randomUUID(),
        tenant,
        timestamp,
        UUID.randomUUID());
  }

  private static int brokenRows(UUID tenant) {
    return database.queryForList("select * from auditservice.broken_rows(?)", tenant).size();
  }
}
