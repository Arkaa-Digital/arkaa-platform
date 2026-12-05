package com.arkaa.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class AuditLogTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  static JdbcTemplate database;

  @BeforeAll
  static void migrate() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "auditservice");
    database = new JdbcTemplate(source);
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
    // Simulate a privileged storage alteration after bypassing triggers.
    database.execute(
        (org.springframework.jdbc.core.ConnectionCallback<Void>)
            connection -> {
              try (var statement = connection.createStatement()) {
                statement.execute("set session_replication_role = replica");
                statement.executeUpdate(
                    "update auditservice.audit_log set entity_type = 'modified'");
                statement.execute("reset session_replication_role");
              }
              return null;
            });
    assertEquals(2, brokenRows(tenant));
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
