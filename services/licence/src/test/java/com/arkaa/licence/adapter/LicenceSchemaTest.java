package com.arkaa.licence.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class LicenceSchemaTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void licenceAndFlagPolicies_otherTenant_cannotReadOrWriteRows() throws SQLException {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "licence_service");
    UUID tenant = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    UUID module = UUID.randomUUID();
    UUID otherTenant = UUID.randomUUID();
    try (var connection = source.getConnection();
        var statement = connection.createStatement()) {
      statement.execute("CREATE ROLE licence_fixture");
      statement.execute("GRANT USAGE ON SCHEMA licence_service TO licence_fixture");
      statement.execute(
          "GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA licence_service TO licence_fixture");
      try (var insert =
          connection.prepareStatement(
              """
              INSERT INTO licence_service.module_master (id, module_code, created_by, updated_by)
              VALUES (?, 'LAB', ?, ?)
              """)) {
        insert.setObject(1, module);
        insert.setObject(2, actor);
        insert.setObject(3, actor);
        insert.executeUpdate();
      }
      connection.setAutoCommit(false);
      statement.execute("SET LOCAL ROLE licence_fixture");
      setTenant(connection, tenant);
      insertLicence(connection, tenant, module, actor);
      try (var insert =
          connection.prepareStatement(
              """
              INSERT INTO licence_service.feature_flag
                  (id, tenant_id, module_id, flag_code, is_enabled, created_by, updated_by)
              VALUES (?, ?, ?, 'LAB.FIXTURE', true, ?, ?)
              """)) {
        insert.setObject(1, UUID.randomUUID());
        insert.setObject(2, tenant);
        insert.setObject(3, module);
        insert.setObject(4, actor);
        insert.setObject(5, actor);
        insert.executeUpdate();
      }
      setTenant(connection, otherTenant);
      try (var rows =
          statement.executeQuery("SELECT count(*) FROM licence_service.tenant_licence")) {
        rows.next();
        assertEquals(0, rows.getInt(1));
      }
      try (var rows = statement.executeQuery("SELECT count(*) FROM licence_service.feature_flag")) {
        rows.next();
        assertEquals(0, rows.getInt(1));
      }
      assertEquals(
          "42501",
          assertThrows(SQLException.class, () -> insertLicence(connection, tenant, module, actor))
              .getSQLState());
      connection.rollback();
    }
  }

  private static void setTenant(java.sql.Connection connection, UUID tenant) throws SQLException {
    try (var statement =
        connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
      statement.setString(1, tenant.toString());
      statement.execute();
    }
  }

  private static void insertLicence(
      java.sql.Connection connection, UUID tenant, UUID module, UUID actor) throws SQLException {
    try (var statement =
        connection.prepareStatement(
            """
            INSERT INTO licence_service.tenant_licence
                (id, tenant_id, module_id, state, created_by, updated_by)
            VALUES (?, ?, ?, 'ACTIVE', ?, ?)
            """)) {
      statement.setObject(1, UUID.randomUUID());
      statement.setObject(2, tenant);
      statement.setObject(3, module);
      statement.setObject(4, actor);
      statement.setObject(5, actor);
      statement.executeUpdate();
    }
  }
}
