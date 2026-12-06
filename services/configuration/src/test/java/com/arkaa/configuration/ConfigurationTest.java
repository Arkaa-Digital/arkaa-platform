package com.arkaa.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.configuration.adapter.out.persistence.ConfigurationStore;
import com.arkaa.configuration.application.ExtValidator;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class ConfigurationTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final PGSimpleDataSource SOURCE = new PGSimpleDataSource();
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID DEPARTMENT = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  private static final JsonMapper JSON = new JsonMapper();

  @BeforeAll
  static void seed() {
    SOURCE.setURL(DATABASE.getJdbcUrl());
    SOURCE.setUser(DATABASE.getUsername());
    SOURCE.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(SOURCE, "configurationservice");
    var jdbc = new JdbcTemplate(SOURCE);
    jdbc.execute("create role configuration_runtime");
    jdbc.execute("grant usage on schema configurationservice to configuration_runtime");
    jdbc.execute(
        "grant select on all tables in schema configurationservice to configuration_runtime");
    jdbc.update(
        """
        insert into configurationservice.config_key_master
        (id, config_key, module_code, data_type, default_value, scope_levels, description, created_by, updated_by)
        values (gen_random_uuid(), 'test.limit', 'CFG', 'INT', '1', '{TENANT,FACILITY,DEPARTMENT}',
                'Test limit', gen_random_uuid(), gen_random_uuid())
        """);
    jdbc.update(
        """
        insert into configurationservice.config_value
        (id, tenant_id, config_key, scope_level, scope_id, value, effective_from, created_by, updated_by)
        select gen_random_uuid(), ?, 'test.limit', level, scope_id, value::jsonb, active_at::timestamptz,
               gen_random_uuid(), gen_random_uuid()
        from (values
          ('TENANT', null, '2', '2025-01-01T00:00:00Z'),
          ('FACILITY', ?::uuid, '3', '2025-01-01T00:00:00Z'),
          ('DEPARTMENT', ?::uuid, '4', '2025-01-01T00:00:00Z'),
          ('DEPARTMENT', ?::uuid, '5', '2027-01-01T00:00:00Z')
        ) as overrides(level, scope_id, value, active_at)
        """,
        TENANT,
        FACILITY,
        DEPARTMENT,
        DEPARTMENT);
    jdbc.update(
        """
        insert into configurationservice.custom_field_master
        (id, tenant_id, entity_type, field_key, label, data_type, validation, required_rule,
         screen_placement, created_by, updated_by)
        values (gen_random_uuid(), ?, 'PATIENT', 'score', 'Score', 'NUMBER', '{"min":1,"max":5}',
                'true', '{}', gen_random_uuid(), gen_random_uuid())
        """,
        TENANT);
  }

  @Test
  void resolvesEffectiveOverridesFromMostSpecificScope() throws Exception {
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var store = store(connection, TENANT);
      assertEquals(4, store.resolve("test.limit", FACILITY, DEPARTMENT, NOW).intValue());
      assertEquals(3, store.resolve("test.limit", FACILITY, UUID.randomUUID(), NOW).intValue());
      assertEquals(2, store.resolve("test.limit", UUID.randomUUID(), null, NOW).intValue());
      assertThrows(IllegalArgumentException.class, () -> store.resolve("unknown", null, null, NOW));
      assertEquals(
          1,
          store(connection, UUID.randomUUID())
              .resolve("test.limit", FACILITY, DEPARTMENT, NOW)
              .intValue());
    }
  }

  @Test
  void validatesExtAgainstActiveTenantAndEntityDefinitions() throws Exception {
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var validator = new ExtValidator(store(connection, TENANT));
      assertEquals(0, errors(validator, "PATIENT", "{\"score\":5}"));
      for (var invalid :
          new String[] {
            "{}", "[]", "{\"score\":6}", "{\"score\":\"5\"}", "{\"score\":3,\"unknown\":1}"
          }) {
        assertEquals(1, errors(validator, "PATIENT", invalid), invalid);
      }
      assertEquals(1, errors(validator, "ENCOUNTER", "{\"score\":5}"));
      var foreign = new ExtValidator(store(connection, UUID.randomUUID()));
      assertEquals(0, errors(foreign, "PATIENT", "{}"));
      assertEquals(1, errors(foreign, "PATIENT", "{\"score\":5}"));
    }
  }

  private static int errors(ExtValidator validator, String entity, String payload) {
    return validator
        .validate(entity, JSON.readTree(payload), "true"::equals, (code, value) -> false)
        .size();
  }

  private static ConfigurationStore store(java.sql.Connection connection, UUID tenant) {
    var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    jdbc.execute("set local role configuration_runtime");
    jdbc.queryForObject(
        "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
    return new ConfigurationStore(jdbc);
  }
}
