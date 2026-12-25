package com.arkaa.platform.persistence;

import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

public final class ServiceMigrations {
  private static final Pattern SCHEMA = Pattern.compile("[a-z][a-z0-9_]{0,54}_service");

  private ServiceMigrations() {}

  public static void migrate(DataSource migrationUser, String schema) {
    if (!SCHEMA.matcher(schema).matches()) {
      throw new IllegalArgumentException("Expected a service schema name");
    }
    var locations =
        new java.util.ArrayList<>(
            java.util.List.of(
                "classpath:db/migration/platform", "classpath:db/migration/" + schema));
    if (java.util.Set.of(
            "patient_service",
            "organisation_service",
            "configuration_service",
            "auth_service",
            "practitioner_service",
            "workflow_service")
        .contains(schema)) locations.add("classpath:db/capture");
    Flyway.configure()
        .dataSource(migrationUser)
        .defaultSchema(schema)
        .locations(locations.toArray(String[]::new))
        .load()
        .migrate();
  }
}
