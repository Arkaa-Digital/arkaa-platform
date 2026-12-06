package com.arkaa.platform.events;

import com.arkaa.platform.persistence.ServiceMigrations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

final class EventDatabase {
  static final String ROLE = "event_runtime";
  static final String PASSWORD = "event-test-fixture";

  private EventDatabase() {}

  static DriverManagerDataSource migrate(String url, String user, String password, String schema) {
    var owner = new DriverManagerDataSource(url, user, password);
    ServiceMigrations.migrate(owner, schema);
    var sql = new JdbcTemplate(owner);
    sql.execute(
        "DO $$ BEGIN CREATE ROLE "
            + ROLE
            + " LOGIN PASSWORD '"
            + PASSWORD
            + "'; EXCEPTION WHEN duplicate_object THEN NULL; END $$");
    sql.execute("GRANT USAGE ON SCHEMA " + schema + " TO " + ROLE);
    sql.execute(
        "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA " + schema + " TO " + ROLE);
    sql.execute("GRANT USAGE ON ALL SEQUENCES IN SCHEMA " + schema + " TO " + ROLE);
    return new DriverManagerDataSource(url, ROLE, PASSWORD);
  }
}
