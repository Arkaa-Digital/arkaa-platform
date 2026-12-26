package com.arkaa.compact.runtime;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import org.springframework.core.env.PropertyResolver;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * One-shot schema migration of a compact runtime (CORE-051). Started with {@code
 * arkaa.compact.migrate=true}, the runtime serves nothing: it migrates the schema of every service
 * in its manifest, each as that schema's owner role (standard 03 §2: the owner runs Flyway, the
 * application role never holds DDL), and stops. The migration login ({@code
 * arkaa.compact.migration.url}, {@code .username}, {@code .password}) must be a member of each
 * {@code <schema>_owner} role that {@code config/provision-service-schemas.sql} creates; it is
 * never one of the services' own logins. Any failure stops the run with the schemas migrated so
 * far.
 */
public final class CompactMigrations {
  private static final System.Logger LOG = System.getLogger(CompactMigrations.class.getName());

  private CompactMigrations() {}

  /** True when the runtime is started to migrate its schemas instead of serving. */
  public static boolean requested(PropertyResolver settings) {
    return settings.getProperty("arkaa.compact.migrate", Boolean.class, false);
  }

  /** The schema a hosted service owns, as provisioned by the platform. */
  static String schema(CompactManifest.Service service) {
    return service.name().toLowerCase(Locale.ROOT) + "_service";
  }

  /**
   * Migrates the schema of every service in the manifest, in start order, and returns the schemas
   * migrated.
   */
  public static List<String> migrate(PropertyResolver settings) throws IOException {
    var manifest =
        CompactManifest.read(Path.of(settings.getRequiredProperty("arkaa.compact.manifest")));
    String url = settings.getRequiredProperty("arkaa.compact.migration.url");
    String username = settings.getRequiredProperty("arkaa.compact.migration.username");
    String password = settings.getRequiredProperty("arkaa.compact.migration.password");
    var migrated = new ArrayList<String>();
    for (var service : manifest.services()) {
      String schema = schema(service);
      var owner = new DriverManagerDataSource(url, username, password);
      owner.setDriverClassName("org.postgresql.Driver");
      var options = new Properties();
      options.setProperty("options", "-c role=" + schema + "_owner");
      owner.setConnectionProperties(options);
      ServiceMigrations.migrate(owner, schema);
      migrated.add(schema);
      LOG.log(System.Logger.Level.INFO, "Migrated {0}", schema);
    }
    return List.copyOf(migrated);
  }
}
