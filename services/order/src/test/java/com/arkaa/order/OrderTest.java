package com.arkaa.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class OrderTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID PATIENT = UUID.randomUUID();
  private static final UUID OPEN = UUID.randomUUID();
  private static final UUID FINISHED = UUID.randomUUID();
  private static final JsonMapper JSON = new JsonMapper();

  @Test
  void orders_needAnOpenEncounterAndActiveItemsAndStayInTheirFacility() throws Exception {
    var admin = prepareDatabase();
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(OrderApplication.class, TestTokens.class)
                .profiles("distributed")
                .properties(
                    "server.port=0",
                    "spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "spring.datasource.username=ord_runtime",
                    "spring.datasource.password=synthetic",
                    "spring.main.lazy-initialization=true",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                    "arkaa.security.audience=sample")
                .run()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String base = "http://127.0.0.1:" + port + "/api/v1";
      String item = "{\"code\":\"CBC\",\"name\":\"Complete blood count\",\"category\":\"LAB\"}";

      String items = base + "/orderable-items";
      assertEquals(403, send(client, "POST", items, "clinician", item, key()).statusCode());
      var created = send(client, "POST", items, "editor", item, key());
      assertEquals(201, created.statusCode(), created.body());
      String cbc = JSON.readTree(created.body()).path("id").asString();
      assertEquals(409, send(client, "POST", items, "editor", item, key()).statusCode());
      assertEquals(
          200, send(client, "GET", items + "/" + cbc, "clinician", "", key()).statusCode());

      String orders = base + "/service-orders";
      assertEquals(
          403, send(client, "POST", orders, "viewer", order(OPEN, cbc), key()).statusCode());
      var unknown = send(client, "POST", orders, "clinician", order(UUID.randomUUID(), cbc), key());
      assertEquals(422, unknown.statusCode());
      assertTrue(unknown.body().contains("ORD-ENCOUNTER-UNKNOWN"));
      var finished = send(client, "POST", orders, "clinician", order(FINISHED, cbc), key());
      assertEquals(422, finished.statusCode());
      assertTrue(finished.body().contains("ORD-ENCOUNTER-FINISHED"));
      String missing = UUID.randomUUID().toString();
      var inactive = send(client, "POST", orders, "clinician", order(OPEN, missing), key());
      assertEquals(422, inactive.statusCode());
      assertTrue(inactive.body().contains("ORD-ITEM-INACTIVE"));
      assertEquals(
          400,
          send(client, "POST", orders, "clinician", "{\"encounterId\":\"" + OPEN + "\"}", key())
              .statusCode());

      String request = key();
      var placed = send(client, "POST", orders, "clinician", order(OPEN, cbc), request);
      assertEquals(201, placed.statusCode(), placed.body());
      var body = JSON.readTree(placed.body());
      assertEquals("PLACED", body.path("status").asString());
      assertEquals(PATIENT.toString(), body.path("patientId").asString());
      var replay = send(client, "POST", orders, "clinician", order(OPEN, cbc), request);
      assertEquals(placed.body(), replay.body());
      String stat = order(OPEN, cbc).replace("ROUTINE", "STAT");
      assertEquals(409, send(client, "POST", orders, "clinician", stat, request).statusCode());

      String url = orders + "/" + body.path("id").asString();
      assertEquals(200, send(client, "GET", url, "clinician", "", key()).statusCode());
      assertEquals(404, send(client, "GET", url, "other", "", key()).statusCode());
      assertEquals(404, send(client, "GET", url, "elsewhere", "", key()).statusCode());

      String cancel = url + "/cancel";
      assertEquals(
          422, send(client, "POST", cancel, "clinician", "{\"reason\":\" \"}", key()).statusCode());
      var cancelled =
          send(client, "POST", cancel, "clinician", "{\"reason\":\"Ordered twice\"}", key());
      assertEquals(200, cancelled.statusCode(), cancelled.body());
      assertEquals("CANCELLED", JSON.readTree(cancelled.body()).path("status").asString());
      assertEquals(
          409,
          send(client, "POST", cancel, "clinician", "{\"reason\":\"Again\"}", key(), "\"1\"")
              .statusCode());
      assertEquals(
          1,
          admin.queryForObject(
              "select count(*) from order_service.service_order_item where status = 'CANCELLED'",
              Integer.class));
      assertEquals(
          2,
          admin.queryForObject(
              "select count(*) from order_service.outbox_event where payload->>'type' like ?",
              Integer.class,
              "ord.order.%"));
      // Audit: one catalogue item, one place, one read and one cancel.
      assertEquals(
          4,
          admin.queryForObject(
              "select count(*) from order_service.outbox_event where payload->>'type' = ?",
              Integer.class,
              "ord.audit.recorded.v1"));
      assertEquals(
          0,
          admin.queryForObject(
              "select count(*) from order_service.outbox_event where payload::text like ?",
              Integer.class,
              "%Fasting%"));
    }
  }

  private static String order(UUID encounter, String item) {
    return """
    {"encounterId":"%s","priority":"ROUTINE","orderableItemIds":["%s"],"clinicalNote":"Fasting"}
    """
        .formatted(encounter, item);
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private static HttpResponse<String> send(
      HttpClient client, String method, String url, String token, String body, String key)
      throws Exception {
    return send(client, method, url, token, body, key, "\"0\"");
  }

  private static HttpResponse<String> send(
      HttpClient client,
      String method,
      String url,
      String token,
      String body,
      String key,
      String match)
      throws Exception {
    return client.send(
        HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + token)
            .header("X-Tenant-Id", (token.equals("other") ? OTHER_TENANT : TENANT).toString())
            .header("X-Facility-Id", (token.equals("elsewhere") ? ACTOR : FACILITY).toString())
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .header("If-Match", match)
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static JdbcTemplate prepareDatabase() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "order_service");
    var admin = new JdbcTemplate(source);
    admin.execute("create role ord_runtime login password 'synthetic'");
    admin.execute("grant usage on schema order_service to ord_runtime");
    admin.execute(
        "grant select, insert, update on all tables in schema order_service to ord_runtime");
    admin.execute(
        "revoke insert, update, delete on order_service.encounter_reference from ord_runtime");
    admin.execute("grant usage on all sequences in schema order_service to ord_runtime");
    for (var encounter : new UUID[] {OPEN, FINISHED}) {
      admin.update(
          """
          insert into order_service.encounter_reference
            (id, tenant_id, facility_id, patient_id, status, created_by, updated_by)
          values (?, ?, ?, ?, ?, ?, ?)
          """,
          encounter,
          TENANT,
          FACILITY,
          PATIENT,
          encounter.equals(OPEN) ? "OPEN" : "FINISHED",
          ACTOR,
          ACTOR);
    }
    return admin;
  }

  static class TestTokens {
    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return token -> {
        var permissions =
            switch (token) {
              case "viewer" -> Map.<String, String>of();
              case "editor" -> Map.of("ORD.ITEM.MANAGE", "TENANT", "ORD.ORDER.VIEW", "TENANT");
              default -> Map.of("ORD.ORDER.VIEW", "FACILITY", "ORD.ORDER.PLACE", "FACILITY");
            };
        return Jwt.withTokenValue(token)
            .header("alg", "RS256")
            .subject(ACTOR.toString())
            .claim("tenant_id", (token.equals("other") ? OTHER_TENANT : TENANT).toString())
            .claim("facility_id", (token.equals("elsewhere") ? ACTOR : FACILITY).toString())
            .claim("permissions", permissions)
            .build();
      };
    }
  }
}
