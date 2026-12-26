package com.arkaa.compact.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** CORE-051: the compact runtime migrates its own service schemas as each schema's owner. */
@Testcontainers
class CompactMigrationsTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void migratesEachManifestServiceAsItsSchemaOwnerAndNothingElse(@TempDir Path directory)
      throws Exception {
    var admin = admin();
    var sql = new JdbcTemplate(admin);
    String provisioning =
        Files.readString(Path.of("..", "..", "config", "provision-service-schemas.sql"));
    sql.execute(provisioning);
    sql.execute(
        "CREATE ROLE compact_migrator LOGIN PASSWORD 'fixture'"
            + " IN ROLE audit_service_owner, organisation_service_owner");

    var migrated = CompactMigrations.migrate(settings(manifest(directory, "[TEN, AUD]"), true));

    assertEquals(List.of("audit_service", "organisation_service"), migrated);
    for (String schema : migrated) {
      Integer applied =
          sql.queryForObject(
              "SELECT count(*) FROM " + schema + ".flyway_schema_history WHERE success",
              Integer.class);
      assertTrue(applied > 0, schema);
    }
    for (String schema : migrated) {
      // Every table, the Flyway history included, belongs to the schema's owner role.
      assertEquals(
          List.of(schema + "_owner"),
          sql.queryForList(
              "SELECT DISTINCT tableowner::text FROM pg_tables WHERE schemaname = ?",
              String.class,
              schema));
    }
    // Change capture comes with every service but audit (platform ServiceMigrations).
    assertFalse(exists(sql, "audit_service.audit_pending"));
    assertTrue(exists(sql, "organisation_service.audit_pending"));
    // A service outside the manifest is left alone.
    assertFalse(exists(sql, "patient_service.flyway_schema_history"));

    // Running again changes nothing.
    var again = settings(manifest(directory, "[TEN, AUD]"), true);
    assertEquals(migrated, CompactMigrations.migrate(again));
  }

  @Test
  void aLoginOutsideTheOwnerRoleIsRefused(@TempDir Path directory) throws Exception {
    var sql = new JdbcTemplate(admin());
    sql.execute(Files.readString(Path.of("..", "..", "config", "provision-service-schemas.sql")));
    sql.execute("CREATE ROLE compact_outsider LOGIN PASSWORD 'fixture'");
    var settings = settings(manifest(directory, "[PAT]"), true);
    settings
        .getPropertySources()
        .addFirst(
            new MapPropertySource(
                "outsider", Map.of("arkaa.compact.migration.username", "compact_outsider")));

    assertThrows(RuntimeException.class, () -> CompactMigrations.migrate(settings));
    assertFalse(exists(sql, "patient_service.flyway_schema_history"));
  }

  @Test
  void migratesOnlyWhenAskedAndOnlyWithMigrationCredentials(@TempDir Path directory)
      throws Exception {
    var manifest = manifest(directory, "[TEN]");
    assertFalse(CompactMigrations.requested(new StandardEnvironment()));
    assertTrue(CompactMigrations.requested(settings(manifest, true)));

    var missing = new StandardEnvironment();
    missing
        .getPropertySources()
        .addFirst(
            new MapPropertySource(
                "fixture", Map.of("arkaa.compact.manifest", manifest.toString())));
    var refused =
        assertThrows(IllegalStateException.class, () -> CompactMigrations.migrate(missing));
    assertTrue(refused.getMessage().contains("arkaa.compact.migration.url"), refused.getMessage());
  }

  @Test
  void aMigrationUrlCannotCarryCredentialsOrOptions(@TempDir Path directory) throws Exception {
    for (String url :
        List.of(
            "jdbc:postgresql://db:5432/arkaa?options=-c%20role%3Dpostgres",
            "jdbc:postgresql://db:5432/arkaa?sslmode=require&password=secret",
            "jdbc:postgresql://db:5432/arkaa?USER=postgres")) {
      var settings = settings(manifest(directory, "[TEN]"), true);
      settings
          .getPropertySources()
          .addFirst(new MapPropertySource("url", Map.of("arkaa.compact.migration.url", url)));
      var refused =
          assertThrows(IllegalArgumentException.class, () -> CompactMigrations.migrate(settings));
      assertFalse(refused.getMessage().contains("secret"), refused.getMessage());
    }
  }

  @Test
  void onlyPlainPostgresUrlsAreAccepted() {
    assertTrue(CompactMigrations.safe("jdbc:postgresql://db:5432/arkaa"));
    assertTrue(CompactMigrations.safe("jdbc:postgresql://db:5432/arkaa?sslmode=verify-full"));
    assertFalse(CompactMigrations.safe("jdbc:mysql://db/arkaa"));
    assertFalse(CompactMigrations.safe("jdbc:postgresql://db/arkaa?Options=-c%20role%3Dx"));
  }

  @Test
  void eachServiceMigratesItsOwnSchema() {
    assertEquals("audit_service", CompactMigrations.schema(CompactManifest.Service.AUDIT));
    assertEquals("auth_service", CompactMigrations.schema(CompactManifest.Service.AUTH));
    assertEquals(
        "organisation_service", CompactMigrations.schema(CompactManifest.Service.ORGANISATION));
    assertEquals(
        "configuration_service", CompactMigrations.schema(CompactManifest.Service.CONFIGURATION));
    assertEquals("workflow_service", CompactMigrations.schema(CompactManifest.Service.WORKFLOW));
    assertEquals("patient_service", CompactMigrations.schema(CompactManifest.Service.PATIENT));
    assertEquals("document_service", CompactMigrations.schema(CompactManifest.Service.DOCUMENT));
  }

  private static boolean exists(JdbcTemplate sql, String relation) {
    return sql.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, relation);
  }

  private static PGSimpleDataSource admin() {
    var admin = new PGSimpleDataSource();
    admin.setURL(DATABASE.getJdbcUrl());
    admin.setUser(DATABASE.getUsername());
    admin.setPassword(DATABASE.getPassword());
    return admin;
  }

  private static Path manifest(Path directory, String modules) throws Exception {
    var manifest = directory.resolve("customer.yaml");
    Files.writeString(
        manifest,
        """
        profile: compact
        runtimes:
          - name: compact
            modules: %s
        """
            .formatted(modules));
    return manifest;
  }

  private static StandardEnvironment settings(Path manifest, boolean migrate) {
    var values = new HashMap<String, Object>();
    values.put("arkaa.compact.manifest", manifest.toString());
    values.put("arkaa.compact.migrate", Boolean.toString(migrate));
    values.put("arkaa.compact.migration.url", DATABASE.getJdbcUrl());
    values.put("arkaa.compact.migration.username", "compact_migrator");
    values.put("arkaa.compact.migration.password", "fixture");
    var environment = new StandardEnvironment();
    environment.getPropertySources().addFirst(new MapPropertySource("fixture", values));
    return environment;
  }
}
