package com.arkaa.organisation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.organisation.adapter.out.persistence.OrganisationStore;
import com.arkaa.organisation.application.Organisation.FacilityInput;
import com.arkaa.organisation.application.Organisation.ProfileInput;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class OrganisationTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID ANOTHER = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final JsonMapper JSON = new JsonMapper();

  @Test
  void publishesTheHttpAndEventOperations() throws Exception {
    try (var http = Files.newBufferedReader(Path.of("../../contracts/openapi.yaml"));
        var events = Files.newBufferedReader(Path.of("../../contracts/asyncapi.yaml"))) {
      var openapi = JSON.valueToTree(new Yaml().load(http));
      var asyncapi = JSON.valueToTree(new Yaml().load(events));
      var facility = openapi.path("paths").path("/api/organisation/v1/facilities");
      assertTrue(facility.path("get").path("responses").has("200"));
      assertTrue(facility.path("post").path("responses").has("201"));
      assertEquals(
          "Idempotency-Key",
          facility.path("post").path("parameters").get(0).path("name").asString());
      var messages = asyncapi.path("components").path("messages");
      assertEquals(
          "organisation.facility.created.v1",
          messages.path("FacilityCreated").path("name").asString());
      assertEquals(
          "organisation.facility.updated.v1",
          messages.path("FacilityUpdated").path("name").asString());
      assertEquals(
          "organisation.facility.deactivated.v1",
          messages.path("FacilityDeactivated").path("name").asString());
    }
  }

  @Test
  void managesTenantProfileAndFacilitiesWithDatabaseIsolation() throws Exception {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "organisationservice");
    var admin = new JdbcTemplate(source);
    admin.execute("create role org_runtime login password 'synthetic'");
    admin.execute("grant usage on schema organisationservice to org_runtime");
    admin.execute(
        "grant select, insert, update on all tables in schema organisationservice to org_runtime");
    admin.execute("grant usage on all sequences in schema organisationservice to org_runtime");
    for (UUID id : new UUID[] {TENANT, ANOTHER}) {
      admin.update(
          """
          insert into organisationservice.tenant_master
            (id, code, legal_name, display_name, slug, tenant_type, country_code, currency_code,
             default_timezone, plan_tier, deployment_profile, data_region, contract_start, primary_contact,
             status, created_by, updated_by)
          values (?, ?, 'Sample Legal', 'Sample', ?, 'CLINIC', 'IN', 'INR', 'Asia/Kolkata', 'STARTER',
                  'COMPACT', 'IN', current_date, '{}', 'ACTIVE', ?, ?)
          """,
          id,
          id.toString().substring(0, 8),
          id.toString(),
          ACTOR,
          ACTOR);
    }
    verifyHttp(admin);
    try (var connection = source.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      var store = new OrganisationStore(jdbc);
      bind(jdbc, TENANT);
      var id = UUID.randomUUID();
      PersistenceContext.run(
          new TenantContext(TENANT),
          ACTOR,
          () -> {
            assertEquals("Sample", store.profile().orElseThrow().fields().displayName());
            assertEquals(
                "New sample",
                store
                    .updateProfile(
                        new ProfileInput("Sample Legal", "New sample", JSON.createObjectNode()), 0)
                    .orElseThrow()
                    .fields()
                    .displayName());
            var input =
                new FacilityInput(
                    "FAC",
                    "Sample Clinic",
                    "CLINIC",
                    JSON.createObjectNode(),
                    "29",
                    "Asia/Kolkata",
                    null);
            assertEquals(id, store.create(id, input, "sample-key").id());
            assertEquals(id, store.create(UUID.randomUUID(), input, "sample-key").id());
            assertEquals(id, store.search("Sample Clinic", "").getFirst().id());
            assertEquals(1, store.update(id, input, 0).orElseThrow().version());
            assertThrows(
                com.arkaa.organisation.application.Organisation.Conflict.class,
                () -> store.deactivate(id, LocalDate.of(3000, 1, 1)));
            assertTrue(store.deactivate(id, LocalDate.of(2026, 1, 1)).orElseThrow().changed());
            assertEquals("INACTIVE", store.facility(id).orElseThrow().status());
            assertEquals(
                false, store.deactivate(id, LocalDate.of(2026, 1, 1)).orElseThrow().changed());
          });
      connection.commit();
      bind(jdbc, ANOTHER);
      PersistenceContext.run(
          new TenantContext(ANOTHER),
          ACTOR,
          () -> {
            assertEquals("Sample", store.profile().orElseThrow().fields().displayName());
            assertTrue(store.facility(id).isEmpty());
            assertTrue(store.search("", "").isEmpty());
          });
      connection.rollback();
    }
  }

  private static void verifyHttp(JdbcTemplate owner) throws Exception {
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(OrganisationApplication.class, TestTokens.class)
                .profiles("distributed")
                .properties(
                    "server.port=0",
                    "spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "spring.datasource.username=org_runtime",
                    "spring.datasource.password=synthetic",
                    "spring.main.lazy-initialization=true",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                    "arkaa.security.audience=sample")
                .run()) {
      app.getBean(com.arkaa.platform.events.KafkaEventRelay.class);
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String origin = "http://127.0.0.1:" + port + "/api/organisation/v1";
      String facilities = origin + "/facilities";
      String input =
          """
          {"code":"HTTP","name":"Sample Test","type":"CLINIC","address":{},
           "stateCode":"29","timezone":"Asia/Kolkata"}
          """;
      assertEquals(403, request(client, "GET", origin + "/profile", "viewer", "").statusCode());
      assertEquals(200, request(client, "GET", origin + "/profile", "editor", "").statusCode());
      var created = request(client, "POST", facilities, "editor", input);
      assertEquals(201, created.statusCode(), created.body());
      var payload = JSON.readTree(created.body());
      assertEquals("HTTP", payload.path("code").asString());
      assertEquals(created.body(), request(client, "POST", facilities, "editor", input).body());
      assertEquals(
          409,
          request(
                  client,
                  "POST",
                  facilities,
                  "editor",
                  input.replace("Sample Test", "Different sample"))
              .statusCode());
      assertEquals(
          409, request(client, "POST", facilities, "editor", input, "different-key").statusCode());
      assertEquals(
          400,
          request(client, "POST", facilities, "editor", input.replace("Sample Test", ""))
              .statusCode());
      var after = request(client, "GET", facilities + "?cursor=HTTP", "editor", "");
      assertEquals(200, after.statusCode());
      assertEquals(0, JSON.readTree(after.body()).path("items").size());
      String facility = facilities + "/" + payload.path("id").asString();
      assertEquals(
          409,
          request(client, "PUT", facility, "editor", input.replace("HTTP", "NEW")).statusCode());
      assertEquals(200, request(client, "PUT", facility, "editor", input).statusCode());
      assertEquals(409, request(client, "PUT", facility, "editor", input).statusCode());
      String deactivate = facility + "/deactivation";
      String effective = "{\"effectiveDate\":\"2026-01-01\"}";
      assertEquals(200, request(client, "PUT", deactivate, "editor", effective).statusCode());
      assertEquals(200, request(client, "PUT", deactivate, "editor", effective).statusCode());
      assertEquals(409, request(client, "PUT", facility, "editor", input).statusCode());
      assertEquals(
          3,
          owner.queryForObject(
              "select count(*) from organisationservice.outbox_event", Integer.class));
    }
  }

  private static HttpResponse<String> request(
      HttpClient client, String method, String url, String token, String body) throws Exception {
    return request(client, method, url, token, body, "http-key");
  }

  private static HttpResponse<String> request(
      HttpClient client, String method, String url, String token, String body, String key)
      throws Exception {
    return client.send(
        HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + token)
            .header("X-Tenant-Id", TENANT.toString())
            .header("X-Facility-Id", ACTOR.toString())
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .header("If-Match", "\"0\"")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  static class TestTokens {
    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return token ->
          Jwt.withTokenValue(token)
              .header("alg", "RS256")
              .subject(ACTOR.toString())
              .claim("tenant_id", TENANT.toString())
              .claim("facility_id", ACTOR.toString())
              .claim(
                  "permissions",
                  token.equals("editor")
                      ? Map.of("TEN.PROFILE.EDIT", "TENANT", "TEN.FACILITY.MANAGE", "TENANT")
                      : Map.of())
              .build();
    }
  }

  private static void bind(JdbcTemplate jdbc, UUID tenant) {
    jdbc.execute("set local role org_runtime");
    jdbc.queryForObject(
        "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
  }
}
