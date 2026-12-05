package com.arkaa.platform.persistence;

import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

public final class ServiceMigrations {
  private static final Pattern SCHEMA = Pattern.compile("[a-z][a-z0-9]{0,55}service");

  private ServiceMigrations() {}

  public static void migrate(DataSource migrationUser, String schema) {
    if (!SCHEMA.matcher(schema).matches()) {
      throw new IllegalArgumentException("Expected a <name>service schema");
    }
    Flyway.configure()
        .dataSource(migrationUser)
        .defaultSchema(schema)
        .locations("classpath:db/migration/platform", "classpath:db/migration/" + schema)
        .load()
        .migrate();
  }
}
