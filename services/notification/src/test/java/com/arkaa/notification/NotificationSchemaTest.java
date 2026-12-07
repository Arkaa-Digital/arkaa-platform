package com.arkaa.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class NotificationSchemaTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UuidV7 IDS = new UuidV7();
  private static final UUID ACTOR = IDS.generate();
  private static final PGSimpleDataSource SOURCE = new PGSimpleDataSource();

  @BeforeAll
  static void migrate() throws SQLException {
    SOURCE.setURL(DATABASE.getJdbcUrl());
    SOURCE.setUser(DATABASE.getUsername());
    SOURCE.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(SOURCE, "notification_service");
    try (var connection = SOURCE.getConnection();
        var statement = connection.createStatement()) {
      statement.execute("create role notification_runtime");
      statement.execute("grant usage on schema notification_service to notification_runtime");
      statement.execute(
          "grant select, insert on all tables in schema notification_service to notification_runtime");
    }
  }

  @ParameterizedTest(name = "{0} isolates tenant rows")
  @MethodSource("tables")
  void tenantIsolation(String table, String fields, String values) throws SQLException {
    var tenant = IDS.generate();
    var other = IDS.generate();
    try (var connection = SOURCE.getConnection();
        var statement = connection.createStatement()) {
      connection.setAutoCommit(false);
      statement.execute("set local role notification_runtime");
      bindTenant(connection, tenant);
      insert(connection, table, fields, values, tenant);
      bindTenant(connection, other);
      insert(connection, table, fields, values, other);
      try (var rows =
          statement.executeQuery(
              "select tenant_id, created_by, version, facility_id, deleted_at, deleted_by from notification_service."
                  + table)) {
        assertTrue(rows.next());
        assertEquals(other, rows.getObject("tenant_id"));
        assertEquals(ACTOR, rows.getObject("created_by"));
        assertEquals(0, rows.getLong("version"));
        assertNull(rows.getObject("deleted_at"));
        assertNull(rows.getObject("deleted_by"));
        assertFalse(rows.next());
      }
      var failure =
          assertThrows(SQLException.class, () -> insert(connection, table, fields, values, tenant));
      assertEquals("42501", failure.getSQLState());
      connection.rollback();
    }
  }

  private static void bindTenant(Connection connection, UUID tenant) throws SQLException {
    try (var statement =
        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
      statement.setString(1, tenant.toString());
      statement.execute();
    }
  }

  private static void insert(
      Connection connection, String table, String fields, String values, UUID tenant)
      throws SQLException {
    var sql =
        "insert into notification_service."
            + table
            + " (id, tenant_id, created_by, updated_by, "
            + fields
            + ") values (?, ?, ?, ?, "
            + values
            + ")";
    try (var statement = connection.prepareStatement(sql)) {
      statement.setObject(1, IDS.generate());
      statement.setObject(2, tenant);
      statement.setObject(3, ACTOR);
      statement.setObject(4, ACTOR);
      statement.executeUpdate();
    }
  }

  private static Stream<Arguments> tables() {
    return Stream.of(
        Arguments.of(
            "notification_template_master",
            "template_code, channel, language, body",
            "'reminder', 'EMAIL', 'en', 'Synthetic reminder'"),
        Arguments.of(
            "notification_rule",
            "trigger_event, recipient_type, channel_priority, template_code",
            "'test.record.created.v1', 'USER', array['EMAIL'], 'reminder'"),
        Arguments.of(
            "notification_log",
            "facility_id, channel, recipient_masked, payload",
            "'018f1234-5678-7123-8123-123456789abc', 'EMAIL', '***', '{}'"));
  }
}
