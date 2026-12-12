package com.arkaa.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.configuration.adapter.out.persistence.ConfigurationStore;
import com.arkaa.configuration.adapter.out.persistence.GlobalIndicatorStore;
import com.arkaa.configuration.application.ExtValidator;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
    ServiceMigrations.migrate(SOURCE, "configuration_service");
    var jdbc = new JdbcTemplate(SOURCE);
    jdbc.execute("create role configuration_runtime");
    jdbc.execute("grant usage on schema configuration_service to configuration_runtime");
    jdbc.execute(
        "grant select on all tables in schema configuration_service to configuration_runtime");
    jdbc.execute(
        "grant insert, update on configuration_service.global_indicator_label to configuration_runtime");
    jdbc.execute("grant insert on configuration_service.config_value to configuration_runtime");

    jdbc.update(
        """
        insert into configuration_service.config_key_master
        (id, tenant_id, is_shared, config_key, module_code, data_type, default_value, scope_levels, description, created_by, updated_by)
        values (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', true, 'test.limit', 'CFG', 'INT', '1', '{TENANT,FACILITY,DEPARTMENT}',
                'Test limit', gen_random_uuid(), gen_random_uuid())
        """);
    jdbc.update(
        "UPDATE configuration_service.config_key_master SET allowed_values = '{\"min\":1,\"max\":9}'::jsonb WHERE config_key = 'test.limit'");
    jdbc.update(
        """
        INSERT INTO configuration_service.config_key_master
          (id, tenant_id, is_shared, config_key, module_code, data_type, default_value,
           scope_levels, description, is_sensitive, requires_approval, created_by, updated_by)
        VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', true,
          'test.protected', 'CFG', 'STRING', '"fixture"'::jsonb, '{TENANT}', 'Protected setting',
          true, true, gen_random_uuid(), gen_random_uuid())
        """);
    jdbc.update(
        """
        insert into configuration_service.config_value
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
        insert into configuration_service.custom_field_master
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

  @Test
  void seedsEveryIndicatorAndKeepsSampleValuesOutOfProduction() throws Exception {
    var jdbc = new JdbcTemplate(SOURCE);
    var expected =
        java.util.stream.IntStream.rangeClosed(1, 41)
            .mapToObj(number -> "GI-%04d".formatted(number))
            .toList();
    assertEquals(
        expected,
        jdbc.queryForList(
            "select indicator_code from configuration_service.global_indicator order by indicator_code",
            String.class));
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var runtime = runtime(connection, TENANT);
      inTenant(
          TENANT,
          () -> {
            assertTrue(indicators(runtime, false).lookup("GI-0001").isEmpty());
            var bloodGroups = indicators(runtime, true).lookup("GI-0001");
            assertEquals("A+", bloodGroups.getFirst().label());
            assertTrue(bloodGroups.stream().allMatch(option -> option.demoOnly()));
            assertTrue(
                indicators(runtime, true).lookup("GI-0008").stream()
                    .noneMatch(option -> option.label().equals("...")));
          });
    }
  }

  @Test
  void catalogue_platformReferenceRows_exposesOnlySharedRowsAndDeniesTenantWrites()
      throws Exception {
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var operations = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      UUID platformTenant = UUID.fromString("00000000-0000-0000-0000-000000000001");
      assertEquals(
          platformTenant,
          operations.queryForObject(
              "select distinct tenant_id from configuration_service.global_indicator", UUID.class));
      operations.update(
          "update configuration_service.global_indicator set is_shared = false where indicator_code = 'GI-0001'");
      operations.execute(
          "grant update on configuration_service.global_indicator to configuration_runtime");

      var tenant = runtime(connection, TENANT);
      assertEquals(
          List.of("GI-0002"),
          tenant.queryForList(
              """
              select indicator_code from configuration_service.global_indicator
              where indicator_code in ('GI-0001', 'GI-0002')
              """,
              String.class));
      assertEquals(
          0,
          tenant.queryForObject(
              """
              select count(*) from configuration_service.global_indicator_detail d
              where not exists (
                  select 1 from configuration_service.global_indicator h where h.id = d.indicator_id)
              """,
              Integer.class));
      assertEquals(
          0,
          tenant.update(
              "update configuration_service.global_indicator set is_shared = false where indicator_code = 'GI-0002'"));
    }
  }

  @Test
  void scopesLabelOverridesToTheTenantAndCachesReadOnlyResults() throws Exception {
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var runtime = runtime(connection, TENANT);
      var catalogue = indicators(runtime, true);
      inTenant(
          TENANT,
          () -> {
            var original = catalogue.lookup("GI-0001").getFirst();
            assertTrue(catalogue.overrideLabel("GI-0001", original.code(), "Example label"));
            var renamed = catalogue.lookup("GI-0001").getFirst();
            assertEquals(original.code(), renamed.code());
            assertEquals(original.value(), renamed.value());
            assertEquals("Example label", renamed.label());
            assertTrue(!catalogue.overrideLabel("GI-0002", original.code(), "Wrong indicator"));
          });
      connection.commit();
      runtime(connection, TENANT);
      TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
      try {
        inTenant(
            TENANT,
            () -> {
              var first = catalogue.lookup("GI-0001");
              assertEquals("Example label", first.getFirst().label());
              assertSame(first, catalogue.lookup("GI-0001"));
            });
        UUID otherTenant = UUID.randomUUID();
        runtime(connection, otherTenant);
        inTenant(
            otherTenant,
            () -> {
              assertEquals("A+", catalogue.lookup("GI-0001").getFirst().label());
            });
      } finally {
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
      }
    }
  }

  @Test
  void deprecationHidesTheOptionWithoutDeletingHistory() throws Exception {
    var administrator = new JdbcTemplate(SOURCE);
    var catalogue = indicators(administrator, true);
    inTenant(
        TENANT,
        () -> {
          var code = catalogue.lookup("GI-0002").getFirst().code();
          assertTrue(catalogue.deprecate(code));
          assertTrue(!catalogue.deprecate(code));
          assertTrue(
              catalogue.lookup("GI-0002").stream().noneMatch(option -> option.code().equals(code)));
          assertEquals(
              Boolean.TRUE,
              administrator.queryForObject(
                  "select is_deprecated from configuration_service.global_indicator_detail where detail_code = ?",
                  Boolean.class,
                  code));
        });
  }

  @Test
  void listsAndChangesOnlyTheCurrentTenantsDisplayText() throws Exception {
    var jdbc = new JdbcTemplate(SOURCE);
    jdbc.execute("alter role configuration_runtime login password 'synthetic'");
    jdbc.execute(
        "grant delete on configuration_service.global_indicator_label to configuration_runtime");
    String tenant = TENANT.toString();
    String other = UUID.randomUUID().toString();
    String values = "/GI-0003/values";
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(ConfigurationApplication.class, TestTokens.class)
                .properties(
                    "server.port=0",
                    "spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "spring.datasource.username=configuration_runtime",
                    "spring.datasource.password=synthetic",
                    "spring.main.lazy-initialization=true",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                    "arkaa.security.audience=sample",
                    "arkaa.configuration.include-demo=true")
                .run()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      var path = "http://127.0.0.1:" + port + "/api/configuration/v1/global-indicators";
      verifySettings(
          client, "http://127.0.0.1:" + port + "/api/configuration/v1/settings", tenant, other);
      var catalog = send(client, path + "?module=PAT", tenant, "GET", "");
      assertEquals(200, catalog.statusCode());
      assertTrue(JSON.readTree(catalog.body()).path("items").get(0).path("locked").asBoolean());
      var a = send(client, path + values, tenant, "GET", "");
      var b = send(client, path + values, other, "GET", "");
      assertEquals(200, a.statusCode());
      assertEquals(a.body(), b.body());
      String code = JSON.readTree(a.body()).path("items").get(0).path("code").asString();
      String label = path + values + "/" + code + "/label";
      String newText = "{\"label\":\"Sample text\"}";

      assertEquals(200, send(client, path + values, tenant + ":viewer", "GET", "").statusCode());
      assertEquals(403, send(client, path + values, tenant + ":role-only", "GET", "").statusCode());
      assertEquals(403, send(client, label, tenant + ":viewer", "PUT", newText).statusCode());
      assertEquals(403, send(client, label, tenant + ":facility", "PUT", newText).statusCode());
      var immutable = send(client, label, tenant, "PUT", "{\"active\":false}");
      assertEquals(409, immutable.statusCode());
      assertEquals(
          "MDM-INDICATOR-IMMUTABLE", JSON.readTree(immutable.body()).path("code").asString());
      var unknown = send(client, path + "/missing/values", tenant, "GET", "");
      assertEquals(404, unknown.statusCode());
      assertEquals(
          "MDM-INDICATOR-NOT-FOUND", JSON.readTree(unknown.body()).path("code").asString());

      // Edit the other tenant's cached value out of band to detect accidental cross-tenant
      // eviction.
      jdbc.update(
          """
          insert into configuration_service.global_indicator_label
            (id, tenant_id, detail_id, display_label, created_by, updated_by)
          select gen_random_uuid(), ?::uuid, id, 'Other text', ?::uuid, ?::uuid
          from configuration_service.global_indicator_detail where detail_code = ?
          """,
          other,
          DEPARTMENT.toString(),
          DEPARTMENT.toString(),
          code);
      assertEquals(204, send(client, label, tenant, "PUT", newText).statusCode());
      assertTrue(send(client, path + values, tenant, "GET", "").body().contains("Sample text"));
      assertEquals(b.body(), send(client, path + values, other, "GET", "").body());
      assertEquals(204, send(client, label, tenant, "DELETE", "").statusCode());
      assertEquals(a.body(), send(client, path + values, tenant, "GET", "").body());
    }
  }

  private static void verifySettings(HttpClient client, String base, String tenant, String other)
      throws Exception {
    var response = send(client, base + "?module=CFG", tenant, "GET", "");
    assertEquals(200, response.statusCode(), response.body());
    var values = JSON.readTree(response.body()).path("items");
    assertEquals(3, values.get(0).path("value").asInt());
    assertEquals("FACILITY", values.get(0).path("source").asString());
    assertTrue(values.get(1).path("value").isNull());
    assertEquals(404, send(client, base + "/missing", tenant, "GET", "").statusCode());
    assertEquals(
        403, send(client, base + "/test.limit", tenant + ":role-only", "GET", "").statusCode());

    var key = base + "/test.limit";
    var override = key + "/overrides/TENANT";
    var history = send(client, override + "/versions", tenant, "GET", "");
    assertEquals(200, history.statusCode(), history.body());
    String head = JSON.readTree(history.body()).get(0).path("id").asString();
    assertEquals(
        403,
        change(
                client,
                override,
                tenant + ":viewer",
                "PUT",
                "{\"value\":8}",
                head,
                UUID.randomUUID())
            .statusCode());
    assertEquals(
        400,
        change(client, override, tenant, "PUT", "{\"value\":80}", head, UUID.randomUUID())
            .statusCode());
    assertEquals(
        409,
        change(client, override, other, "PUT", "{\"value\":8}", head, UUID.randomUUID())
            .statusCode());
    assertEquals(
        409,
        change(
                client,
                base + "/test.protected/overrides/TENANT",
                tenant,
                "PUT",
                "{\"value\":\"fixture\"}",
                "none",
                UUID.randomUUID())
            .statusCode());

    var request = UUID.randomUUID();
    var saved = change(client, override, tenant, "PUT", "{\"value\":8}", head, request);
    assertEquals(200, saved.statusCode(), saved.body());
    String savedId = JSON.readTree(saved.body()).path("id").asString();
    assertEquals(
        saved.body(),
        change(client, override, tenant, "PUT", "{\"value\":8}", head, request).body());

    var cleared = change(client, override, tenant, "DELETE", "", savedId, UUID.randomUUID());
    assertEquals(200, cleared.statusCode(), cleared.body());
    assertTrue(JSON.readTree(cleared.body()).path("cleared").asBoolean());
    String clearedId = JSON.readTree(cleared.body()).path("id").asString();
    var restored =
        change(client, override + "/rollback", tenant, "POST", "", clearedId, UUID.randomUUID());
    assertEquals(200, restored.statusCode(), restored.body());
    assertEquals(8, JSON.readTree(restored.body()).path("value").asInt());
    assertEquals(
        1, JSON.readTree(send(client, key, other, "GET", "").body()).path("value").asInt());
    assertTrue(
        JSON.readTree(
                send(client, base + "/test.protected/overrides/TENANT/versions", tenant, "GET", "")
                    .body())
            .isEmpty());
  }

  private static HttpResponse<String> change(
      HttpClient client,
      String url,
      String token,
      String method,
      String body,
      String match,
      UUID request)
      throws Exception {
    return send(
        client,
        url,
        token,
        method,
        body,
        Map.of("If-Match", "\"" + match + "\"", "Idempotency-Key", request.toString()));
  }

  private static HttpResponse<String> send(
      HttpClient client, String url, String token, String method, String body) throws Exception {
    return send(client, url, token, method, body, Map.of());
  }

  private static HttpResponse<String> send(
      HttpClient client,
      String url,
      String token,
      String method,
      String body,
      Map<String, String> headers)
      throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + token.replace(':', '.'))
            .header("X-Tenant-Id", token.split(":")[0])
            .header("X-Facility-Id", FACILITY.toString())
            .header("Content-Type", "application/json")
            .method(
                method,
                body.isEmpty()
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    headers.forEach(request::header);
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  static class TestTokens {
    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return token ->
          Jwt.withTokenValue(token)
              .header("alg", "RS256")
              .subject(DEPARTMENT.toString())
              .claim("tenant_id", token.split("\\.")[0])
              .claim("facility_id", FACILITY.toString())
              .claim("realm_access", Map.of("roles", List.of("tenant-admin")))
              .claim("permissions", indicatorPermissions(token))
              .build();
    }
  }

  private static void inTenant(UUID tenant, Runnable action) {
    PersistenceContext.run(new TenantContext(tenant), DEPARTMENT, action);
  }

  private static GlobalIndicatorStore indicators(JdbcTemplate jdbc, boolean demo) {
    return new GlobalIndicatorStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC), demo);
  }

  private static int errors(ExtValidator validator, String entity, String payload) {
    return validator
        .validate(entity, JSON.readTree(payload), "true"::equals, (code, value) -> false)
        .size();
  }

  private static ConfigurationStore store(java.sql.Connection connection, UUID tenant) {
    return new ConfigurationStore(runtime(connection, tenant));
  }

  private static JdbcTemplate runtime(java.sql.Connection connection, UUID tenant) {
    var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    jdbc.execute("set local role configuration_runtime");
    jdbc.queryForObject(
        "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
    return jdbc;
  }

  private static Map<String, String> indicatorPermissions(String token) {
    if (token.endsWith(".role-only")) return Map.of();
    if (token.endsWith(".viewer"))
      return Map.of("MDM.MASTER.VIEW", "TENANT", "CFG.SETTINGS.VIEW", "TENANT");
    return Map.of(
        "CFG.SETTINGS.VIEW",
        "TENANT",
        "CFG.SETTINGS.EDIT",
        token.endsWith(".facility") ? "FACILITY" : "TENANT",
        "MDM.MASTER.VIEW",
        "TENANT",
        "MDM.MASTER.EDIT",
        token.endsWith(".facility") ? "FACILITY" : "TENANT");
  }
}
