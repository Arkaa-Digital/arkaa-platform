package com.arkaa.licence.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.licence.domain.LicencePolicy.Access;
import com.arkaa.licence.domain.LicencePolicy.State;
import com.arkaa.licence.storage.EntitlementStore;
import com.arkaa.licence.web.EntitlementController;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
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
          "GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA licence_service TO licence_fixture");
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
      try (var insert =
          connection.prepareStatement(
              """
              INSERT INTO licence_service.module_master
                  (id, module_code, required_module_codes, created_by, updated_by)
              VALUES (?, 'REPORTS', ARRAY['LAB'], ?, ?)
              """)) {
        insert.setObject(1, UUID.randomUUID());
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
      connection.commit();
      var reader = new PGSimpleDataSource();
      reader.setURL(DATABASE.getJdbcUrl());
      reader.setUser(DATABASE.getUsername());
      reader.setPassword(DATABASE.getPassword());
      reader.setOptions("-c role=licence_fixture");
      var repository = new EntitlementStore(reader, Duration.ofDays(30));
      var effective = repository.resolve(tenant, "LAB", Instant.now());
      assertEquals(Access.READ_WRITE, effective.access());
      assertEquals(Map.of("LAB.FIXTURE", true), effective.flags());
      assertEquals(Access.DENIED, repository.resolve(otherTenant, "LAB", Instant.now()).access());
      var controller = new EntitlementController(repository, Clock.systemUTC());
      assertEquals(effective, controller.entitlement(session(tenant), "LAB").getBody());
      assertEquals(
          Access.DENIED,
          ((EntitlementStore.Entitlement)
                  controller.entitlement(session(otherTenant), "LAB").getBody())
              .access());
      assertEquals(HttpStatus.FORBIDDEN, controller.entitlement(null, "LAB").getStatusCode());
      assertEquals(
          HttpStatus.BAD_REQUEST, controller.entitlement(session(tenant), "lab").getStatusCode());
      var now = Instant.now();
      assertTrue(repository.change(tenant, actor, "REPORTS", State.ACTIVE, -1, now));
      assertThrows(
          IllegalArgumentException.class,
          () -> repository.change(tenant, actor, "LAB", State.SUSPENDED, 0, now));
      assertEquals(Access.READ_WRITE, repository.resolve(tenant, "LAB", now).access());
      assertTrue(repository.change(tenant, actor, "REPORTS", State.EXPIRED, 0, now));
      assertTrue(repository.change(tenant, actor, "LAB", State.SUSPENDED, 0, now));
      assertFalse(repository.change(tenant, actor, "LAB", State.SUSPENDED, 0, now));
      assertEquals(
          Access.READ_ONLY, repository.resolve(tenant, "LAB", now.plusSeconds(1)).access());
      statement.execute("SET LOCAL ROLE licence_fixture");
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

  private static Jwt session(UUID tenant) {
    return Jwt.withTokenValue("fixture")
        .header("alg", "RS256")
        .claim("tenant_id", tenant.toString())
        .claim("typ", "Bearer")
        .expiresAt(Instant.now().plusSeconds(60))
        .build();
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
